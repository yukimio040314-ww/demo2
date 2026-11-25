package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.ProductCategory;
import com.example.mall.mapper.ProductCategoryMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.NlSearchResponse.Resolved;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 自然语言查询解析器：规则层 → 模型补全 → 白名单校验。
 *
 * <p>设计约束（见 EXTENSION_DESIGN_V2 第 3.1 节）：</p>
 * <ol>
 *   <li>规则层永远先跑，模型只补规则没识别出的字段，不推翻规则结果；</li>
 *   <li>模型输出必须逐字段过白名单，字段名、类目、品牌、价格区间、排序枚举全部校验；</li>
 *   <li>解析结果最终只能拼成 {@code ProductRequests.Query}，不允许出现 SQL 片段或自由排序表达式；</li>
 *   <li>任何异常（超时、JSON 非法、无 Key）都退化为规则结果，再退化为普通关键词。</li>
 * </ol>
 */
@Service
public class NlQueryParser {
    private static final Logger log = LoggerFactory.getLogger(NlQueryParser.class);

    /** 排序口语词，按长度降序匹配，避免"销量高"被"销量"抢先命中后留下"高"。 */
    private static final Map<String, String> SORT_WORDS = new LinkedHashMap<>();
    /** 类目口语词：key 为类目名里必然出现的片段，value 为可映射到该类目的词。 */
    private static final Map<String, String> CATEGORY_SYNONYMS = new LinkedHashMap<>();
    /** 无信息量的词，只用于净化关键词残句。 */
    private static final Set<String> STOP_WORDS = new LinkedHashSet<>();
    /** 宽泛类目词：只用来定位类目，不留作关键词，否则会把检索收得过窄。 */
    private static final Set<String> GENERIC_CATEGORY_TOKENS = Set.of(
            "数码", "数码产品", "电子", "电子产品", "3c", "智能硬件", "家居", "居家", "家装", "家具", "家纺",
            "小家电", "家电", "厨具", "厨电", "服装", "服饰", "衣服", "鞋包");

    static {
        SORT_WORDS.put("销量最高", "sales");
        SORT_WORDS.put("销量高", "sales");
        SORT_WORDS.put("卖得好", "sales");
        SORT_WORDS.put("卖的好", "sales");
        SORT_WORDS.put("销量", "sales");
        SORT_WORDS.put("热销", "sales");
        SORT_WORDS.put("最热", "sales");
        SORT_WORDS.put("热门", "sales");
        SORT_WORDS.put("人气", "sales");
        SORT_WORDS.put("从低到高", "price_asc");
        SORT_WORDS.put("从高到低", "price_desc");
        SORT_WORDS.put("价格低", "price_asc");
        SORT_WORDS.put("价格高", "price_desc");
        SORT_WORDS.put("性价比", "price_asc");
        SORT_WORDS.put("便宜", "price_asc");
        SORT_WORDS.put("实惠", "price_asc");
        SORT_WORDS.put("低价", "price_asc");
        SORT_WORDS.put("划算", "price_asc");
        SORT_WORDS.put("高端", "price_desc");
        SORT_WORDS.put("贵", "price_desc");
        SORT_WORDS.put("最新", "default");
        SORT_WORDS.put("新款", "default");
        SORT_WORDS.put("上新", "default");

        CATEGORY_SYNONYMS.put("数码", "数码,数码产品,电子,电子产品,3c,耳机,耳麦,蓝牙耳机,手写板,平板,键盘,鼠标,音箱,音响,相机,充电器,数据线,智能硬件");
        CATEGORY_SYNONYMS.put("家居", "家居,居家,家装,家具,家纺,厨具,厨电,家电,小家电,咖啡机,灯具,吊灯,台灯,氛围灯,夜灯,灯,收纳,水杯,杯,锅,餐具");
        CATEGORY_SYNONYMS.put("服装", "服装,服饰,衣服,上衣,针织,毛衣,外套,鞋,鞋包,包,背包,双肩包,单肩包,穿搭,裤,裙,帽");

        STOP_WORDS.add("有没有");
        STOP_WORDS.add("推荐");
        STOP_WORDS.add("帮我");
        STOP_WORDS.add("帮忙");
        STOP_WORDS.add("给我");
        STOP_WORDS.add("适合");
        STOP_WORDS.add("想要");
        STOP_WORDS.add("想买");
        STOP_WORDS.add("找找");
        STOP_WORDS.add("看看");
        STOP_WORDS.add("一下");
        STOP_WORDS.add("一个");
        STOP_WORDS.add("一款");
        STOP_WORDS.add("商品");
        STOP_WORDS.add("东西");
        STOP_WORDS.add("请问");
        STOP_WORDS.add("你好");
        STOP_WORDS.add("谢谢");
        STOP_WORDS.add("预算");
        STOP_WORDS.add("价格");
        STOP_WORDS.add("元");
        STOP_WORDS.add("块钱");
        STOP_WORDS.add("限制");
        STOP_WORDS.add("左右");
        // 疑问与比较口吻：问法本身不含商品信息，留在关键词里会变成 LIKE '怎么选'
        for (String word : new String[]{"怎么选", "如何选", "选哪个", "哪个好", "哪款好", "哪个", "哪款",
                "怎么", "如何", "值得买", "值得", "好不好", "推荐吗", "对比", "比较"}) {
            STOP_WORDS.add(word);
        }
        for (String word : new String[]{"的", "了", "要", "想", "买", "找", "给", "我", "你", "和他", "和", "与", "及", "或者", "或",
                "还", "也", "就", "是", "有点", "稍微", "比较", "最好", "可以", "能", "吗", "呢", "啊", "吧", "款", "个", "件",
                "放", "摆", "用"}) {
            STOP_WORDS.add(word);
        }
    }

    private static final Pattern RANGE = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:元|块钱|块)?\\s*(?:-|~|—|－|到|至)\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern MAX_PREFIX = Pattern.compile("(?:不超过|不高于|低于|小于|不到|最多|预算为|预算)\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern MAX_SUFFIX = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:元|块钱|块|rmb)?\\s*(?:以内|以下|之内|内|封顶)");
    private static final Pattern MIN_PREFIX = Pattern.compile("(?:高于|大于|超过|至少|不低于|不少于)\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern MIN_SUFFIX = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:元|块钱|块)?\\s*(?:以上|起步|起)");
    private static final Pattern UNIT_THOUSAND = Pattern.compile("(\\d+)?\\s*千\\s*元?\\s*(?:以内|以下|之内|内|封顶)");
    private static final Pattern UNIT_HUNDRED = Pattern.compile("(\\d+)?\\s*百\\s*元?\\s*(?:以内|以下|之内|内|封顶)");
    private static final Pattern CN_NUMBER = Pattern.compile("([零一二三四五六七八九十百千万两]+)(?=\\s*(?:元|块钱|块|钱|以内|以下|之内|以上|左右|封顶|内))");
    private static final Pattern JSON_FENCE = Pattern.compile("```(?:json)?\\s*([\\s\\S]*?)```");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\p{Punct}，。！？、；：“”‘’（）《》【】…—～·]+");
    private static final int MAX_KEYWORD_LENGTH = 30;
    private static final BigDecimal PRICE_CEILING = new BigDecimal("100000");
    private static final long CATALOG_TTL_MILLIS = 60_000L;
    /** 词典刷新失败后的重试间隔，避免一次抖动让词典空转整个 TTL。 */
    private static final long CATALOG_RETRY_MILLIS = 5_000L;

    private final ProductCategoryMapper categoryMapper;
    private final ProductMapper productMapper;
    private final ChatLanguageModel model;
    private final boolean llmAvailable;

    private volatile NlCatalog catalog = NlCatalog.empty();
    private volatile long catalogLoadedAt = 0L;

    public NlQueryParser(ProductCategoryMapper categoryMapper, ProductMapper productMapper,
                         @Value("${mall.ai.enabled:false}") boolean enabled,
                         @Value("${mall.ai.api-key:}") String apiKey,
                         @Value("${mall.ai.base-url:https://api.deepseek.com}") String baseUrl,
                         @Value("${mall.ai.model:deepseek-chat}") String modelName,
                         @Value("${mall.ai.nl-search.timeout-ms:800}") long timeoutMillis) {
        this.categoryMapper = categoryMapper;
        this.productMapper = productMapper;
        boolean usable = enabled && apiKey != null && !apiKey.isBlank();
        this.llmAvailable = usable;
        // 解析只要求结构化输出，温度固定 0、不重试，超时即降级，避免把 800ms 的预算花在重试上
        this.model = usable ? OpenAiChatModel.builder()
                .baseUrl(baseUrl).apiKey(apiKey).modelName(modelName)
                .temperature(0.0).timeout(Duration.ofMillis(Math.max(300, timeoutMillis))).maxRetries(0)
                .build() : null;
    }

    /** 解析结果：结构化条件 + 来源标记。 */
    public record Outcome(Resolved resolved, String source, List<String> dropped) {
    }

    public Outcome parse(String raw) {
        return parse(raw, catalog());
    }

    /** 供单元测试直接注入词典，避免依赖数据库。 */
    public Outcome parse(String raw, NlCatalog catalog) {
        String normalized = normalize(raw);
        if (normalized.isEmpty()) {
            return new Outcome(new Resolved(null, null, null, null, null, null), "FALLBACK", List.of());
        }
        Candidate rule = applyRules(normalized, catalog);
        boolean ruleHit = rule.any();

        List<String> dropped = new ArrayList<>();
        Candidate merged = rule;
        boolean fromLlm = false;
        Candidate llm = llmAvailable ? askModel(normalized, catalog) : null;
        if (llm != null) {
            merged = new Candidate(rule);
            fromLlm = fillGaps(merged, llm, catalog, dropped);
        }

        sanitize(merged, dropped);

        if (!merged.any()) {
            // 规则与模型都没识别出条件：退化为普通关键词搜索，保留用户原话（截断）
            String fallback = normalized.length() > MAX_KEYWORD_LENGTH ? normalized.substring(0, MAX_KEYWORD_LENGTH) : normalized;
            return new Outcome(new Resolved(fallback, null, null, null, null, null), "FALLBACK", dropped);
        }
        // 只有提取到结构化条件（价格/类目/品牌/排序）才算"理解"成功；
        // 仅剩一个关键词说明只是退化成普通搜索，如实标注 FALLBACK。
        boolean structured = merged.categoryId != null || merged.brand != null
                || merged.minPrice != null || merged.maxPrice != null || merged.sort != null;
        String source = fromLlm ? "LLM" : (ruleHit && structured ? "RULE" : "FALLBACK");
        return new Outcome(merged.toResolved(), source, dropped);
    }

    // ---------------------------------------------------------------- 规则层

    private Candidate applyRules(String text, NlCatalog catalog) {
        Candidate candidate = new Candidate();
        String rest = normalizeChineseNumbers(text);

        // 1) 价格：区间优先，其次上限，再次下限，最后处理"千元内/百元内"
        Matcher range = RANGE.matcher(rest);
        if (range.find()) {
            BigDecimal left = new BigDecimal(range.group(1));
            BigDecimal right = new BigDecimal(range.group(2));
            candidate.minPrice = left.min(right);
            candidate.maxPrice = left.max(right);
            rest = cut(rest, range);
        } else {
            PriceHit hit = findPrice(rest);
            if (hit != null) {
                candidate.minPrice = hit.min;
                candidate.maxPrice = hit.max;
                rest = hit.rest;
            }
        }

        // 2) 排序
        for (Map.Entry<String, String> entry : SORT_WORDS.entrySet()) {
            if (candidate.sort != null) break;
            int index = rest.indexOf(entry.getKey());
            if (index >= 0) {
                candidate.sort = entry.getValue();
                rest = cut(rest, index, index + entry.getKey().length());
            }
        }

        // 3) 类目：按词长降序，长词优先，避免"包"抢走"背包"
        List<Map.Entry<String, Long>> tokens = new ArrayList<>(catalog.categoryTokens().entrySet());
        tokens.sort(Comparator.comparingInt((Map.Entry<String, Long> e) -> e.getKey().length()).reversed()
                .thenComparing(Map.Entry::getKey));
        for (Map.Entry<String, Long> token : tokens) {
            if (!catalog.leafCategoryIds().contains(token.getValue())) continue;
            int index = rest.toLowerCase().indexOf(token.getKey());
            if (index >= 0) {
                candidate.categoryId = token.getValue();
                // 具体品类词（台灯/耳机/咖啡机）同时留作关键词：只按大类检索，
                // "台灯怎么选"会变成"家居用品怎么选"，咖啡机也会挤进对比
                if (keepsAsKeyword(token.getKey(), catalog, token.getValue())) {
                    candidate.keyword = token.getKey();
                }
                rest = cut(rest, index, index + token.getKey().length());
                break;
            }
        }

        // 4) 品牌：同样长词优先
        List<String> brands = new ArrayList<>(catalog.brands());
        brands.sort(Comparator.comparingInt(String::length).reversed());
        String upper = rest.toUpperCase();
        for (String brand : brands) {
            int index = upper.indexOf(brand);
            if (index >= 0) {
                candidate.brand = brand;
                rest = cut(rest, index, index + brand.length());
                break;
            }
        }

        // 5) 关键词残句
        String tail = residual(rest);
        if (tail != null) {
            candidate.keyword = candidate.keyword == null ? tail : candidate.keyword + " " + tail;
        }
        return candidate;
    }

    /** 具体品类词才算关键词；宽泛类目词（家居/数码）留作关键词会把结果收得太窄。 */
    private boolean keepsAsKeyword(String token, NlCatalog catalog, Long categoryId) {
        if (token.length() < 2 || GENERIC_CATEGORY_TOKENS.contains(token)) return false;
        String name = catalog.categoryNames().get(categoryId);
        return name == null || !name.toLowerCase().equals(token);
    }

    private record PriceHit(BigDecimal min, BigDecimal max, String rest) {
    }

    /** 上限与下限分别抽取：一句话里可能同时出现"100 元以上 300 元以下"。 */
    private PriceHit findPrice(String text) {
        BigDecimal min = null;
        BigDecimal max = null;
        String rest = text;
        Matcher matcher = MAX_PREFIX.matcher(rest);
        if (matcher.find()) {
            max = new BigDecimal(matcher.group(1));
            rest = cut(rest, matcher);
        } else if ((matcher = UNIT_THOUSAND.matcher(rest)).find()) {
            max = new BigDecimal(matcher.group(1) == null ? "1000" : String.valueOf(Integer.parseInt(matcher.group(1)) * 1000));
            rest = cut(rest, matcher);
        } else if ((matcher = UNIT_HUNDRED.matcher(rest)).find()) {
            max = new BigDecimal(matcher.group(1) == null ? "100" : String.valueOf(Integer.parseInt(matcher.group(1)) * 100));
            rest = cut(rest, matcher);
        } else if ((matcher = MAX_SUFFIX.matcher(rest)).find()) {
            max = new BigDecimal(matcher.group(1));
            rest = cut(rest, matcher);
        }
        if ((matcher = MIN_PREFIX.matcher(rest)).find()) {
            min = new BigDecimal(matcher.group(1));
            rest = cut(rest, matcher);
        } else if ((matcher = MIN_SUFFIX.matcher(rest)).find()) {
            min = new BigDecimal(matcher.group(1));
            rest = cut(rest, matcher);
        }
        return min == null && max == null ? null : new PriceHit(min, max, rest);
    }

    private String residual(String text) {
        String rest = text;
        for (String word : STOP_WORDS) rest = rest.replace(word, " ");
        rest = PUNCTUATION.matcher(rest).replaceAll(" ");
        // 只保留汉字、字母、数字与空白：表情符号等装饰字符不应进入关键词
        rest = rest.replaceAll("[^\\p{IsHan}\\p{L}\\p{N}\\s]", " ");
        rest = rest.replaceAll("\\s+", " ").trim();
        if (rest.isEmpty()) return null;
        return rest.length() > MAX_KEYWORD_LENGTH ? rest.substring(0, MAX_KEYWORD_LENGTH).trim() : rest;
    }

    // ---------------------------------------------------------------- 模型层

    private Candidate askModel(String raw, NlCatalog catalog) {
        try {
            String prompt = buildPrompt(raw, catalog);
            String output = model.generate(prompt);
            return readJson(output);
        } catch (Exception exception) {
            log.warn("自然语言解析模型不可用，降级为规则解析: {}", exception.getMessage());
            return null;
        }
    }

    private String buildPrompt(String raw, NlCatalog catalog) {
        StringBuilder categories = new StringBuilder();
        catalog.categoryNames().forEach((id, name) -> categories.append(id).append('=').append(name).append("；"));
        return """
                你是电商搜索条件解析器。只输出一个 JSON 对象，不要解释文字，不要 Markdown 代码块。
                JSON 字段：keyword(string|null), categoryId(number|null), brand(string|null),
                minPrice(number|null), maxPrice(number|null), sort("price_asc"|"price_desc"|"sales"|"default")。
                规则：
                1. categoryId 只能取下面列表里的 id，无法确定填 null；
                2. brand 只能取下面列表里的品牌原样值，无法确定填 null；
                3. 价格：500以内→maxPrice=500；1000以上→minPrice=1000；300-800→minPrice=300,maxPrice=800；
                4. sort：销量/热销→sales，便宜/性价比→price_asc，贵/高端→price_desc，未提及→default；
                5. keyword 只保留描述商品本身的词，不要重复已归入类目或品牌的词，没有则填 null。
                可用类目：%s
                可用品牌：%s
                用户输入：%s
                """.formatted(categories.isEmpty() ? "无" : categories, catalog.brands().isEmpty() ? "无" : String.join("、", catalog.brands()), raw);
    }

    @SuppressWarnings("unchecked")
    private Candidate readJson(String output) {
        if (output == null || output.isBlank()) return null;
        String json = output.trim();
        Matcher fence = JSON_FENCE.matcher(json);
        if (fence.find()) json = fence.group(1).trim();
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            Map<String, Object> map = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json.substring(start, end + 1), Map.class);
            Candidate candidate = new Candidate();
            Object keyword = map.get("keyword");
            if (keyword instanceof String text && !text.isBlank()) candidate.keyword = text.trim();
            candidate.categoryId = toLong(map.get("categoryId"));
            Object brand = map.get("brand");
            if (brand instanceof String text && !text.isBlank()) candidate.brand = text.trim();
            candidate.minPrice = toDecimal(map.get("minPrice"));
            candidate.maxPrice = toDecimal(map.get("maxPrice"));
            Object sort = map.get("sort");
            if (sort instanceof String text) candidate.sort = text.trim();
            return candidate;
        } catch (Exception exception) {
            log.warn("自然语言解析返回非法 JSON，已丢弃: {}", exception.getMessage());
            return null;
        }
    }

    private static Long toLong(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value instanceof String text && text.matches("\\d{1,9}")) return Long.parseLong(text);
        return null;
    }

    private static BigDecimal toDecimal(Object value) {
        if (value instanceof Number number) return new BigDecimal(number.toString());
        if (value instanceof String text && text.matches("\\d{1,6}(\\.\\d{1,2})?")) return new BigDecimal(text);
        return null;
    }

    /** 模型只补空缺，并且每个字段都要过白名单；返回是否真的采纳了模型字段。 */
    private boolean fillGaps(Candidate target, Candidate llm, NlCatalog catalog, List<String> dropped) {
        boolean changed = false;
        if (target.categoryId == null && llm.categoryId != null) {
            if (catalog.leafCategoryIds().contains(llm.categoryId)) {
                target.categoryId = llm.categoryId;
                changed = true;
            } else {
                dropped.add("categoryId=" + llm.categoryId);
            }
        }
        if (target.brand == null && llm.brand != null) {
            String brand = llm.brand.trim().toUpperCase();
            if (catalog.brands().contains(brand)) {
                target.brand = brand;
                changed = true;
            } else {
                // 品牌不在库内：降级为关键词，而不是直接丢弃，避免用户意图丢失
                target.keyword = target.keyword == null ? llm.brand.trim() : target.keyword;
                dropped.add("brand=" + llm.brand);
            }
        }
        if (target.minPrice == null && llm.minPrice != null) {
            target.minPrice = llm.minPrice;
            changed = true;
        }
        if (target.maxPrice == null && llm.maxPrice != null) {
            target.maxPrice = llm.maxPrice;
            changed = true;
        }
        if (target.sort == null && llm.sort != null) {
            if (SORT_ENUM.contains(llm.sort)) {
                target.sort = llm.sort;
                changed = true;
            } else {
                dropped.add("sort=" + llm.sort);
            }
        }
        if (target.keyword == null && llm.keyword != null && !llm.keyword.isBlank()) {
            target.keyword = llm.keyword.length() > MAX_KEYWORD_LENGTH ? llm.keyword.substring(0, MAX_KEYWORD_LENGTH) : llm.keyword;
            changed = true;
        }
        return changed;
    }

    private static final Set<String> SORT_ENUM = Set.of("price_asc", "price_desc", "sales", "default");

    // ---------------------------------------------------------------- 白名单

    private void sanitize(Candidate candidate, List<String> dropped) {
        if (candidate.minPrice != null) {
            if (candidate.minPrice.signum() < 0 || candidate.minPrice.compareTo(PRICE_CEILING) > 0) {
                dropped.add("minPrice=" + candidate.minPrice);
                candidate.minPrice = null;
            }
        }
        if (candidate.maxPrice != null) {
            if (candidate.maxPrice.signum() <= 0 || candidate.maxPrice.compareTo(PRICE_CEILING) > 0) {
                dropped.add("maxPrice=" + candidate.maxPrice);
                candidate.maxPrice = null;
            }
        }
        if (candidate.minPrice != null && candidate.maxPrice != null && candidate.minPrice.compareTo(candidate.maxPrice) >= 0) {
            dropped.add("minPrice>=maxPrice");
            candidate.minPrice = null;
        }
        if (candidate.sort != null && !SORT_ENUM.contains(candidate.sort)) {
            dropped.add("sort=" + candidate.sort);
            candidate.sort = null;
        }
        if (candidate.keyword != null) {
            String keyword = candidate.keyword.replaceAll("[\\p{Cntrl}]", "").trim();
            candidate.keyword = keyword.isEmpty() ? null : (keyword.length() > MAX_KEYWORD_LENGTH ? keyword.substring(0, MAX_KEYWORD_LENGTH) : keyword);
        }
    }

    // ---------------------------------------------------------------- 工具

    static String normalize(String raw) {
        if (raw == null) return "";
        String text = raw.replace('\u3000', ' ').replaceAll("[\\p{Cntrl}]", " ").trim();
        // 全角数字/字母转半角，避免"５００以内"识别失败
        StringBuilder builder = new StringBuilder(text.length());
        for (char ch : text.toCharArray()) {
            if (ch >= '０' && ch <= '９') builder.append((char) (ch - '０' + '0'));
            else if (ch >= 'Ａ' && ch <= 'Ｚ') builder.append((char) (ch - 'Ａ' + 'A'));
            else if (ch >= 'ａ' && ch <= 'ｚ') builder.append((char) (ch - 'ａ' + 'a'));
            else builder.append(ch);
        }
        String normalized = builder.toString().replaceAll("\\s+", " ").trim();
        return normalized.length() > 200 ? normalized.substring(0, 200) : normalized;
    }

    static String normalizeChineseNumbers(String text) {
        // 口语"一千五"=1500、"三百五"=350，先补齐末位单位再统一转阿拉伯数字
        String prepared = text.replaceAll("(千)([一二三四五六七八九两])(?=$)", "$1$2百")
                .replaceAll("(百)([一二三四五六七八九两])(?=$)", "$1$2十");
        Matcher matcher = CN_NUMBER.matcher(prepared);
        StringBuilder builder = new StringBuilder();
        while (matcher.find()) {
            int value = chineseToInt(matcher.group(1));
            matcher.appendReplacement(builder, value > 0 ? String.valueOf(value) : matcher.group(1));
        }
        matcher.appendTail(builder);
        return builder.toString();
    }

    static int chineseToInt(String text) {
        Map<Character, Integer> digits = new HashMap<>();
        digits.put('零', 0); digits.put('一', 1); digits.put('二', 2); digits.put('两', 2); digits.put('三', 3);
        digits.put('四', 4); digits.put('五', 5); digits.put('六', 6); digits.put('七', 7); digits.put('八', 8); digits.put('九', 9);
        int total = 0;
        int section = 0;
        int number = 0;
        for (char ch : text.toCharArray()) {
            if (digits.containsKey(ch)) {
                number = digits.get(ch);
            } else if (ch == '十') {
                section += (number == 0 ? 1 : number) * 10;
                number = 0;
            } else if (ch == '百') {
                section += (number == 0 ? 1 : number) * 100;
                number = 0;
            } else if (ch == '千') {
                section += (number == 0 ? 1 : number) * 1000;
                number = 0;
            } else if (ch == '万') {
                total += (section + number) * 10000;
                section = 0;
                number = 0;
            } else {
                return -1;
            }
        }
        int tail = number;
        if (text.length() >= 2) {
            char last = text.charAt(text.length() - 1);
            char previous = text.charAt(text.length() - 2);
            if (digits.containsKey(last)) {
                if (previous == '千') tail = digits.get(last) * 100;
                else if (previous == '百') tail = digits.get(last) * 10;
            }
        }
        return total + section + tail;
    }

    private static String cut(String text, Matcher matcher) {
        return cut(text, matcher.start(), matcher.end());
    }

    private static String cut(String text, int start, int end) {
        return text.substring(0, start) + " " + text.substring(end);
    }

    // ---------------------------------------------------------------- 词典快照

    public NlCatalog catalog() {
        long now = System.currentTimeMillis();
        if (catalogLoadedAt > 0 && now - catalogLoadedAt < CATALOG_TTL_MILLIS) return catalog;
        synchronized (this) {
            if (catalogLoadedAt > 0 && now - catalogLoadedAt < CATALOG_TTL_MILLIS) return catalog;
            try {
                refreshCatalog();
                catalogLoadedAt = now;
            } catch (Exception exception) {
                // 词典刷新失败不应让搜索不可用：继续用上一次快照，首次则用空词典（退化为关键词搜索）。
                // 但失败不能记满一个 TTL，否则一次 DB 抖动会让词典空转整轮，这里 5 秒后重试。
                log.warn("搜索词典刷新失败，沿用旧快照: {}", exception.getMessage());
                catalogLoadedAt = now - CATALOG_TTL_MILLIS + CATALOG_RETRY_MILLIS;
            }
            return catalog;
        }
    }

    private void refreshCatalog() {
        List<ProductCategory> categories = categoryMapper.selectList(
                new LambdaQueryWrapper<ProductCategory>().eq(ProductCategory::getStatus, 1));
        Map<Long, String> names = new LinkedHashMap<>();
        Map<String, Long> tokens = new HashMap<>();
        Set<Long> parents = new LinkedHashSet<>();
        for (ProductCategory category : categories) {
            names.put(category.getId(), category.getName());
            tokens.put(category.getName().toLowerCase(), category.getId());
            if (category.getParentId() != null && category.getParentId() > 0) parents.add(category.getParentId());
        }
        Set<Long> leafIds = new LinkedHashSet<>();
        for (ProductCategory category : categories) {
            if (!parents.contains(category.getId())) leafIds.add(category.getId());
        }
        for (Map.Entry<String, String> entry : CATEGORY_SYNONYMS.entrySet()) {
            Long targetId = null;
            for (ProductCategory category : categories) {
                if (category.getName().contains(entry.getKey())) {
                    targetId = category.getId();
                    break;
                }
            }
            if (targetId == null) continue;
            for (String token : entry.getValue().split(",")) {
                if (!token.isBlank()) tokens.putIfAbsent(token.trim().toLowerCase(), targetId);
            }
        }
        Set<String> brands = new LinkedHashSet<>();
        for (String brand : productMapper.listActiveBrands()) {
            if (brand == null) continue;
            String normalized = brand.trim().toUpperCase(java.util.Locale.ROOT);
            if (!normalized.isEmpty()) brands.add(normalized);
        }
        catalog = new NlCatalog(Map.copyOf(tokens), Map.copyOf(names), Set.copyOf(leafIds), Set.copyOf(brands));
    }

    boolean llmAvailable() {
        return llmAvailable;
    }

    /** 可变解析中间态，仅在解析过程中使用，不对外暴露。 */
    private static final class Candidate {
        String keyword;
        Long categoryId;
        String brand;
        BigDecimal minPrice;
        BigDecimal maxPrice;
        String sort;

        Candidate() {
        }

        Candidate(Candidate other) {
            this.keyword = other.keyword;
            this.categoryId = other.categoryId;
            this.brand = other.brand;
            this.minPrice = other.minPrice;
            this.maxPrice = other.maxPrice;
            this.sort = other.sort;
        }

        boolean any() {
            return keyword != null || categoryId != null || brand != null || minPrice != null || maxPrice != null || sort != null;
        }

        Resolved toResolved() {
            return new Resolved(keyword, categoryId, brand, minPrice, maxPrice, sort);
        }
    }
}
