package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.entity.KnowledgeArticle;
import com.example.mall.mapper.KnowledgeArticleMapper;
import com.example.mall.vo.KnowledgeCitation;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 平台规则检索：关键词抽取 + 三档降级 + 复合重排。
 *
 * <p>不做向量检索：DeepSeek 只有 chat 接口没有 embedding，为 20 条规则再挂一个模型服务不划算。
 * MySQL ngram 全文索引够用，但实测对单字和整句都无效，所以这里的关键词抽取不是优化项而是必需项。</p>
 *
 * <p>“是否尝试过检索”与“是否命中”是两件事：前者决定要不要在提示词里告知模型“这是规则问题但没查到”，
 * 后者决定回答能否带引用。商品导购类问题不触发检索，避免知识库反过来污染导购。</p>
 */
@Service
public class KnowledgeService {
    /** 领域词表：命中任意一个才认为这是规则类问题，宁可漏检也不误检商品导购。 */
    private static final List<String> DOMAIN_WORDS = List.of(
            "货到付款", "纳税人识别号", "退货退款", "仅退款", "电子发票", "优惠券", "满减",
            "退货", "退款", "换货", "发票", "税号", "红冲", "作废", "售后", "到账", "审核",
            "发货", "签收", "物流", "包邮", "运费", "账号", "注销", "限领", "叠加", "有效期", "过期", "开票", "报销");
    private static final int MAX_KEYWORDS = 3;
    private static final int MAX_SNIPPET = 300;

    private final KnowledgeArticleMapper articleMapper;

    public KnowledgeService(KnowledgeArticleMapper articleMapper) {
        this.articleMapper = articleMapper;
    }

    /**
     * @param attempted 是否判定为规则类问题；true 且 citations 为空时，提示词应要求模型明说“未查到”
     */
    public record SearchResult(List<KnowledgeCitation> citations, boolean attempted) {
        public boolean hit() {
            return !citations.isEmpty();
        }
    }

    public SearchResult search(String question, int limit) {
        List<String> words = keywords(question);
        if (words.isEmpty()) return new SearchResult(List.of(), false);

        int pool = Math.max(limit * 3, 10);
        List<KnowledgeArticle> hits = articleMapper.searchAllKeywords(booleanQuery(words), pool);
        if (hits.isEmpty()) hits = articleMapper.searchAnyKeyword(String.join(" ", words), pool);
        if (hits.isEmpty()) hits = articleMapper.searchLike(words, pool);

        // ngram 会把“货到付款”切成 bigram 并可能命中“待付款”，所以要求关键词原文真实出现，
        // 同义词交给 keywords 字段维护，比在代码里堆同义词表清晰。
        hits = hits.stream().filter(article -> matchesOriginal(article, words)).collect(Collectors.toList());
        if (hits.isEmpty()) return new SearchResult(List.of(), true);

        return new SearchResult(rank(hits, words).stream().limit(limit).map(this::toCitation).toList(), true);
    }

    /** 把命中条目拼成带编号的资料段，供提示词注入与无模型兜底直接使用。 */
    public String render(List<KnowledgeCitation> citations) {
        if (citations.isEmpty()) return "";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < citations.size(); i++) {
            KnowledgeCitation citation = citations.get(i);
            text.append("[资料").append(i + 1).append("] ").append(citation.title())
                    .append("（更新于 ").append(citation.updatedAt()).append("）\n")
                    .append(citation.snippet()).append("\n\n");
        }
        return text.toString().trim();
    }

    public PageResult<KnowledgeArticle> page(String keyword, int page, int size, boolean includeOffline) {
        LambdaQueryWrapper<KnowledgeArticle> query = new LambdaQueryWrapper<KnowledgeArticle>()
                .orderByDesc(KnowledgeArticle::getPriority).orderByDesc(KnowledgeArticle::getId);
        if (!includeOffline) query.eq(KnowledgeArticle::getStatus, 1);
        if (keyword != null && !keyword.isBlank()) {
            String like = keyword.trim();
            query.and(w -> w.like(KnowledgeArticle::getTitle, like).or().like(KnowledgeArticle::getCategory, like)
                    .or().like(KnowledgeArticle::getKeywords, like));
        }
        Page<KnowledgeArticle> loaded = articleMapper.selectPage(
                new Page<>(Math.max(1, page), Math.min(Math.max(1, size), 50)), query);
        Page<KnowledgeArticle> result = new Page<>(loaded.getCurrent(), loaded.getSize(), loaded.getTotal());
        result.setRecords(loaded.getRecords());
        return PageResult.of(result);
    }

    public KnowledgeArticle detail(Long id) {
        KnowledgeArticle article = articleMapper.selectById(id);
        if (article == null) throw new BusinessException(404, "知识条目不存在");
        return article;
    }

    public KnowledgeArticle save(Long id, String title, String category, String content, String keywords, Integer priority) {
        if (title == null || title.isBlank()) throw new BusinessException("标题不能为空");
        if (content == null || content.isBlank()) throw new BusinessException("正文不能为空");
        KnowledgeArticle article = id == null ? new KnowledgeArticle() : detail(id);
        Long duplicated = articleMapper.selectCount(new LambdaQueryWrapper<KnowledgeArticle>()
                .eq(KnowledgeArticle::getTitle, title.trim()).ne(id != null, KnowledgeArticle::getId, id));
        if (duplicated != null && duplicated > 0) throw new BusinessException("已存在同名条目");
        article.setTitle(title.trim());
        article.setCategory(category == null || category.isBlank() ? "其他" : category.trim());
        article.setContent(content.trim());
        article.setKeywords(keywords == null ? "" : keywords.trim());
        article.setPriority(priority == null ? 0 : priority);
        if (id == null) {
            article.setStatus(1);
            articleMapper.insert(article);
        } else {
            articleMapper.updateById(article);
        }
        return article;
    }

    /** 下线而非删除：历史引用不能断链，管理端仍能看到。 */
    public void changeStatus(Long id, int value) {
        KnowledgeArticle article = detail(id);
        article.setStatus(value == 1 ? 1 : 0);
        articleMapper.updateById(article);
    }

    private List<String> keywords(String question) {
        if (question == null || question.isBlank()) return List.of();
        List<String> found = DOMAIN_WORDS.stream().filter(question::contains).collect(Collectors.toList());
        // 长词优先：命中“退货退款”后不再重复保留“退货”“退款”，否则布尔 AND 会互相拖累
        found.sort(Comparator.comparingInt(String::length).reversed());
        List<String> picked = new ArrayList<>();
        for (String word : found) {
            if (picked.stream().anyMatch(exist -> exist.contains(word))) continue;
            picked.add(word);
            if (picked.size() >= MAX_KEYWORDS) break;
        }
        return picked;
    }

    private String booleanQuery(List<String> words) {
        return words.stream().map(word -> "+" + word).collect(Collectors.joining(" "));
    }

    private boolean matchesOriginal(KnowledgeArticle article, List<String> words) {
        String haystack = (article.getTitle() + " " + article.getContent() + " " + article.getKeywords());
        return words.stream().anyMatch(haystack::contains);
    }

    /**
     * 分数不可跨查询比较（同一句“退款”可能只有 0.03，而“发票 红冲”有 0.9），
     * 所以主权重给命中词数与标题命中，score 只做同查询内的归一化微调。
     */
    private List<KnowledgeArticle> rank(List<KnowledgeArticle> hits, List<String> words) {
        double max = hits.stream().mapToDouble(item -> item.getScore() == null ? 0 : item.getScore()).max().orElse(1);
        final double maxScore = max <= 0 ? 1 : max;
        return hits.stream()
                .sorted(Comparator.comparingDouble((KnowledgeArticle item) -> weight(item, words, maxScore)).reversed()
                        .thenComparing(KnowledgeArticle::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(KnowledgeArticle::getId))
                .collect(Collectors.toList());
    }

    private double weight(KnowledgeArticle article, List<String> words, double maxScore) {
        String haystack = article.getTitle() + " " + article.getContent() + " " + article.getKeywords();
        long hitWords = words.stream().filter(haystack::contains).count();
        boolean titleHit = words.stream().anyMatch(article.getTitle()::contains);
        double normalized = (article.getScore() == null ? 0 : article.getScore()) / maxScore;
        return hitWords * 3 + (titleHit ? 2 : 0) + (article.getPriority() == null ? 0 : article.getPriority()) * 0.5 + normalized;
    }

    private KnowledgeCitation toCitation(KnowledgeArticle article) {
        return new KnowledgeCitation(article.getId(), article.getTitle(), snippet(article.getContent()),
                article.getScore() == null ? 0 : Math.round(article.getScore() * 1000) / 1000.0,
                article.getUpdatedAt() == null ? LocalDate.now() : article.getUpdatedAt().toLocalDate());
    }

    private String snippet(String content) {
        if (content == null) return "";
        String flat = content.replace("\r", "").replace("\n", " ").trim();
        if (flat.length() <= MAX_SNIPPET) return flat;
        String cut = flat.substring(0, MAX_SNIPPET);
        int stop = Math.max(cut.lastIndexOf('。'), cut.lastIndexOf('；'));
        return stop > MAX_SNIPPET / 2 ? cut.substring(0, stop + 1) : cut + "…";
    }
}
