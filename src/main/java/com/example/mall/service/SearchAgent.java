package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 商品检索 Agent：只做检索与打分，不写文案。
 *
 * <p>检索条件全部下推 SQL（上下架、库存、价格区间、类目、关键词），评分来自评价表实时统计，
 * 不把"没有评价"当成低分——只在理由里如实写"暂无评价"。这样推荐理由是用户能复核的，
 * 也让比较 Agent 有稳定的排序输入。</p>
 */
@Service
public class SearchAgent {
    private static final int SCAN_LIMIT = 24;
    private static final int EVAL_LIMIT = 8;
    private static final int RESULT_LIMIT = 5;
    /** 场景 → 相关商品词。关键词放宽后用它兜住语义，避免"通勤装备"推荐出台灯。 */
    private static final Map<String, List<String>> SCENE_HINTS = Map.ofEntries(
            Map.entry("通勤", List.of("耳机", "背包", "包", "手写板", "便携")),
            Map.entry("办公", List.of("手写板", "台灯", "咖啡", "办公")),
            Map.entry("学习", List.of("手写板", "台灯", "耳机")),
            Map.entry("宿舍", List.of("台灯", "氛围灯", "耳机", "收纳")),
            Map.entry("居家", List.of("氛围灯", "台灯", "咖啡", "杯")),
            Map.entry("卧室", List.of("氛围灯", "台灯", "助眠", "灯")),
            Map.entry("客厅", List.of("氛围灯", "灯", "咖啡")),
            Map.entry("出差", List.of("背包", "便携", "耳机")),
            Map.entry("旅行", List.of("背包", "便携", "耳机")),
            Map.entry("运动", List.of("手环", "耳机", "运动")),
            Map.entry("送礼", List.of("礼盒", "咖啡", "灯")),
            Map.entry("咖啡", List.of("咖啡", "杯")));
    /** 空间 → 相关商品词。和场景词表一样只在命中 ≥2 时收敛，命中 1 件会误杀。 */
    private static final Map<String, List<String>> SPACE_HINTS = Map.ofEntries(
            Map.entry("桌面", List.of("台灯", "手写板", "咖啡机")),
            Map.entry("床头", List.of("台灯", "氛围灯", "夜灯")),
            Map.entry("小户型", List.of("台灯", "落地灯", "氛围灯", "收纳")),
            Map.entry("小房间", List.of("台灯", "氛围灯", "收纳")),
            Map.entry("宿舍", List.of("台灯", "氛围灯", "手写板")),
            Map.entry("大空间", List.of("落地灯", "氛围灯")));

    private final ProductMapper productMapper;
    private final ProductReviewMapper reviewMapper;
    private final FootprintService footprintService;

    public SearchAgent(ProductMapper productMapper, ProductReviewMapper reviewMapper,
                       FootprintService footprintService) {
        this.productMapper = productMapper;
        this.reviewMapper = reviewMapper;
        this.footprintService = footprintService;
    }

    /**
     * @param score  0~1.1，评分/销量/偏好三项加权，个性化再加 0.08
     * @param reason 可直接展示给用户的推荐依据
     */
    public record Candidate(Product product, BigDecimal rating, long reviewCount, double score, String reason) {
        public Long id() { return product.getId(); }
        public String name() { return product.getName(); }
        public BigDecimal price() { return product.getPrice() == null ? BigDecimal.ZERO : product.getPrice(); }
    }

    public record Result(List<Candidate> candidates, int scanned, String filter, boolean relaxed) {
        public boolean empty() { return candidates.isEmpty(); }
    }

    public Result search(RequirementAgent.Requirement requirement, Long userId) {
        List<Product> products = query(requirement, requirement.keyword());
        boolean relaxed = false;
        if (products.isEmpty() && requirement.keyword() != null) {
            // 关键词太窄时保留预算与品类再试一次，并在结果里标明"已放宽关键词"
            products = query(requirement, null);
            relaxed = !products.isEmpty();
        }
        if (products.isEmpty()) {
            return new Result(List.of(), 0, filterText(requirement, relaxed), relaxed);
        }
        // 关键词可能被解析成多个词（"通勤 降噪"）：名称命中最可信，其次才是描述命中，
        // 最后按主品类收敛，避免"耳机怎么选"变成"耳机和手写板怎么选"
        products = preferNameHits(products, requirement.keyword());
        if (relaxed) products = preferScene(products, requirement.scene());
        // 关键词没锁定品类时才看空间："买个台灯放桌面"由关键词定品类，空间不该改它
        if (requirement.keyword() == null) products = preferSpace(products, requirement.space());
        products = preferMainCategory(products);

        int maxSales = products.stream().map(product -> product.getSales() == null ? 0 : product.getSales())
                .max(Integer::compareTo).orElse(0);
        Set<Long> viewed = viewedIds(userId);
        List<Product> evaluated = products.stream().limit(EVAL_LIMIT).toList();
        // 口碑一次批量查完，避免逐个商品查一次评分（8 件商品原本要 8 条聚合 SQL）
        Map<Long, ProductReviewMapper.ProductRating> ratings = ratingsOf(evaluated);
        List<Candidate> candidates = new ArrayList<>();
        for (Product product : evaluated) {
            ProductReviewMapper.ProductRating stat = ratings.get(product.getId());
            BigDecimal rating = stat == null || stat.getAverage() == null ? BigDecimal.ZERO : stat.getAverage();
            long reviewCount = stat == null || stat.getTotal() == null ? 0 : stat.getTotal();
            boolean prefHit = hitPreference(product, requirement.preferences());
            boolean viewedHit = viewed.contains(product.getId());
            double score = score(product, rating, maxSales, prefHit, viewedHit);
            candidates.add(new Candidate(product, rating, reviewCount, score,
                    reason(product, rating, reviewCount, prefHit, viewedHit)));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(candidate -> candidate.product().getSales() == null ? 0 : candidate.product().getSales(),
                        Comparator.reverseOrder()));
        return new Result(candidates.stream().limit(RESULT_LIMIT).toList(), products.size(),
                filterText(requirement, relaxed), relaxed);
    }

    private List<Product> query(RequirementAgent.Requirement requirement, String keyword) {
        LambdaQueryWrapper<Product> query = new LambdaQueryWrapper<Product>()
                .select(Product::getId, Product::getSellerId, Product::getCategoryId, Product::getName,
                        Product::getBrand, Product::getDescription, Product::getMainImage, Product::getPrice,
                        Product::getStock, Product::getSales, Product::getStatus)
                .eq(Product::getStatus, 1)
                .gt(Product::getStock, 0)
                .ge(requirement.budgetMin() != null, Product::getPrice, requirement.budgetMin())
                .le(requirement.budgetMax() != null, Product::getPrice, requirement.budgetMax())
                .eq(requirement.categoryId() != null, Product::getCategoryId, requirement.categoryId())
                .eq(requirement.brand() != null, Product::getBrand, requirement.brand())
                .orderByDesc(Product::getSales)
                .last("LIMIT " + SCAN_LIMIT);
        if (keyword != null) {
            // 多词按 OR 召回；整串 LIKE 会把"通勤 降噪"当成一个词，结果永远为空
            String[] terms = keyword.split("\\s+");
            query.and(wrapper -> {
                for (int index = 0; index < terms.length; index++) {
                    if (index > 0) wrapper.or();
                    String term = terms[index];
                    wrapper.like(Product::getName, term)
                            .or().like(Product::getBrand, term)
                            .or().like(Product::getDescription, term);
                }
            });
        }
        return productMapper.selectList(query);
    }

    /** 名称命中优先于描述命中：描述里"可配降噪耳机使用"的手写板不应挤进对比。 */
    private List<Product> preferNameHits(List<Product> products, String keyword) {
        if (keyword == null) return products;
        String[] terms = keyword.split("\\s+");
        List<Product> byName = products.stream()
                .filter(product -> anyMatch(nullToEmpty(product.getName()), terms)).toList();
        if (!byName.isEmpty()) return byName;
        List<Product> byText = products.stream().filter(product -> anyMatch(
                nullToEmpty(product.getName()) + nullToEmpty(product.getBrand())
                        + nullToEmpty(product.getDescription()), terms)).toList();
        return byText.isEmpty() ? products : byText;
    }

    /** 关键词放宽后按场景收敛：通勤优先耳机/背包，卧室优先灯，而不是全站销量榜。 */
    private List<Product> preferScene(List<Product> products, String scene) {
        if (scene == null) return products;
        List<String> hints = SCENE_HINTS.get(scene);
        if (hints == null || hints.isEmpty()) return products;
        List<Product> hit = products.stream().filter(product -> {
            String text = nullToEmpty(product.getName()) + nullToEmpty(product.getDescription())
                    + nullToEmpty(product.getBrand());
            return hints.stream().anyMatch(text::contains);
        }).toList();
        return hit.size() >= 2 ? hit : products;
    }

    /** 空间收敛：用户说"桌面/床头/小户型"时，把明显放不进去或不相干的品类排掉。 */
    private List<Product> preferSpace(List<Product> products, String space) {
        if (space == null) return products;
        List<String> hints = SPACE_HINTS.get(space);
        if (hints == null || hints.isEmpty()) return products;
        List<Product> hit = products.stream().filter(product -> {
            String text = nullToEmpty(product.getName()) + nullToEmpty(product.getDescription());
            return hints.stream().anyMatch(text::contains);
        }).toList();
        return hit.size() >= 2 ? hit : products;
    }

    /** 主品类优先：同品类有 2 件以上时只在同品类内比较，避免跨品类对比没有可比性。 */
    private List<Product> preferMainCategory(List<Product> products) {
        Map<Long, List<Product>> groups = products.stream()
                .filter(product -> product.getCategoryId() != null)
                .collect(java.util.stream.Collectors.groupingBy(Product::getCategoryId,
                        java.util.LinkedHashMap::new, java.util.stream.Collectors.toList()));
        if (groups.isEmpty()) return products;
        List<Product> largest = groups.values().stream()
                .max(Comparator.comparingInt(List::size)).orElse(products);
        return largest.size() >= 2 ? largest : products;
    }

    private boolean anyMatch(String text, String[] terms) {
        for (String term : terms) {
            if (!term.isBlank() && text.contains(term)) return true;
        }
        return false;
    }

    private double score(Product product, BigDecimal rating, int maxSales, boolean prefHit, boolean viewedHit) {
        double ratingNorm = rating == null || rating.signum() == 0 ? 0.5
                : Math.min(1.0, rating.doubleValue() / 5.0);
        int sales = product.getSales() == null ? 0 : product.getSales();
        double salesNorm = maxSales <= 0 ? 0.5 : Math.min(1.0, (double) sales / maxSales);
        double score = 0.5 * ratingNorm + 0.3 * salesNorm + 0.2 * (prefHit ? 1 : 0);
        return viewedHit ? Math.min(1.1, score + 0.08) : score;
    }

    private String reason(Product product, BigDecimal rating, long reviewCount, boolean prefHit, boolean viewedHit) {
        List<String> parts = new ArrayList<>();
        if (reviewCount > 0) {
            parts.add("评分 " + rating.setScale(1, RoundingMode.HALF_UP) + "（" + reviewCount + " 条）");
        } else {
            parts.add("暂无评价");
        }
        if (prefHit) {
            String hit = firstHit(product);
            if (hit != null) parts.add("命中「" + hit + "」");
        }
        if (viewedHit) parts.add("你浏览过");
        Integer sales = product.getSales();
        if (parts.size() < 3 && sales != null && sales > 0) parts.add("销量 " + sales);
        return String.join(" · ", parts);
    }

    private String firstHit(Product product) {
        String text = nullToEmpty(product.getName()) + nullToEmpty(product.getDescription());
        for (String preference : List.of("降噪", "续航", "轻便", "便携", "静音", "颜值", "防水", "快充",
                "无线", "舒适", "透气", "大容量", "保温", "护眼", "智能", "极简")) {
            if (text.contains(preference)) return preference;
        }
        return null;
    }

    private boolean hitPreference(Product product, List<String> preferences) {
        if (preferences == null || preferences.isEmpty()) return false;
        String text = nullToEmpty(product.getName()) + nullToEmpty(product.getDescription())
                + nullToEmpty(product.getBrand());
        return preferences.stream().anyMatch(text::contains);
    }

    private Set<Long> viewedIds(Long userId) {
        if (userId == null) return Set.of();
        try {
            return new LinkedHashSet<>(footprintService.preferredIds(userId, 20));
        } catch (RuntimeException exception) {
            return Set.of();
        }
    }

    /** 一次取回这批商品的口碑；统计失败按"暂无评价"处理，不能因此让推荐整段失败。 */
    private Map<Long, ProductReviewMapper.ProductRating> ratingsOf(List<Product> products) {
        if (products.isEmpty()) return Map.of();
        try {
            return reviewMapper.ratingOf(products.stream().map(Product::getId).toList()).stream()
                    .collect(Collectors.toMap(ProductReviewMapper.ProductRating::getProductId, Function.identity()));
        } catch (RuntimeException exception) {
            return Map.of();
        }
    }

    private String filterText(RequirementAgent.Requirement requirement, boolean relaxed) {
        List<String> parts = new ArrayList<>();
        if (requirement.budgetMax() != null) {
            parts.add("预算 ¥" + requirement.budgetMax() + " 以内");
        } else if (requirement.budgetMin() != null) {
            parts.add("预算 ¥" + requirement.budgetMin() + " 以上");
        }
        if (requirement.keyword() != null) parts.add("关键词「" + requirement.keyword() + "」");
        if (requirement.scene() != null) parts.add("场景 " + requirement.scene());
        if (requirement.space() != null) parts.add("空间 " + requirement.space());
        if (requirement.preferences() != null && !requirement.preferences().isEmpty()) {
            parts.add("偏好 " + String.join("/", requirement.preferences()));
        }
        if (relaxed) parts.add("已放宽关键词");
        return parts.isEmpty() ? "全站在售商品" : String.join(" · ", parts);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
