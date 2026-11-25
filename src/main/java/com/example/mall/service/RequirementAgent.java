package com.example.mall.service;

import com.example.mall.vo.NlSearchResponse;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 需求理解 Agent：把一句口语拆成可检索的条件，判断信息是否足够。
 *
 * <p>这一层刻意保持确定性：预算、类目、品牌交给 {@link NlQueryParser}（规则优先、模型只补空缺、
 * 字段过白名单），场景/空间/偏好/数量由固定词表提取。只有确认"缺品类"时才追问，且一次只问一个问题——
 * 追问本身也是成本，问多了用户直接关掉面板。</p>
 */
@Service
public class RequirementAgent {
    /** 场景词：value 是归一化后的场景名，用于搭配与推荐理由。 */
    private static final Map<String, String> SCENES = new LinkedHashMap<>();
    /** 偏好词：会参与检索打分与推荐理由，不做同义词扩展，避免把"降噪"匹配到所有耳机。 */
    private static final List<String> PREFERENCES = List.of(
            "降噪", "续航", "轻便", "轻量", "便携", "静音", "颜值", "防水", "快充",
            "无线", "舒适", "透气", "大容量", "保温", "护眼", "智能", "极简");
    private static final List<String> SPACE_WORDS = List.of("小户型", "大空间", "桌面", "床头", "小房间", "宿舍");
    private static final List<String> BUNDLE_WORDS = List.of("搭配", "套装", "配齐", "一起买", "全套", "清单", "组合", "凑单");
    private static final List<String> CART_WORDS = List.of("加购", "加入购物车", "放入购物车", "放进购物车", "购物车");
    private static final List<String> ORDER_WORDS = List.of("下单", "直接买", "拍下", "结算", "买了");
    private static final List<String> PERSONALIZE_WORDS = List.of("根据我的", "猜你喜欢", "适合我", "我的偏好", "个性化");
    private static final Pattern SPACE = Pattern.compile("(\\d{1,3})\\s*(?:平米|平方米|平|㎡)");
    private static final Pattern QUANTITY = Pattern.compile("(\\d{1,2})\\s*(?:件|个|台|只|份|条|瓶|盒)");
    /** 解析器切掉价格后可能留下的残词：它们不构成商品信号，不能让"预算 300 以内"被当成已明确需求。 */
    private static final List<String> EMPTY_KEYWORDS = List.of(
            "以内", "以下", "左右", "之内", "封顶", "预算", "商品", "东西", "好物", "价位", "价格",
            "礼物", "礼品", "送人", "送朋友", "自用", "随便");
    /** 模糊表达：整词命中才丢弃，避免把"点心礼盒"这类真实商品名误伤成"点"。 */
    private static final List<String> FUZZY_TOKENS = List.of(
            "点", "些", "什么", "啥", "随便", "看看", "逛逛", "还没", "还没想好", "没想好", "想好", "买点", "一些");
    /** 单字品类词是真实需求（"买个灯"），其余单字（"点/没/想/好"）一律视为无信息。 */
    private static final List<String> SINGLE_CHAR_CATEGORIES = List.of(
            "灯", "包", "衣", "鞋", "杯", "锅", "书", "笔", "表", "伞");
    /** 动作/指令词：属于意图，不属于商品，留在关键词里会把检索带偏。 */
    private static final List<String> INSTRUCTION_TOKENS = List.of(
            "搭配", "套装", "一套", "配齐", "一起买", "全套", "清单", "组合", "凑单",
            "然后", "下单", "加购", "加入购物车", "直接买", "结算", "帮我", "帮忙", "请", "麻烦",
            "选", "挑", "两款", "几款", "这几");
    /**
     * 修饰词：只能删词本身，不能整词丢弃。
     * "重视降噪"里"降噪"才是需求，整词删掉会让关键词只剩"续航"。
     */
    private static final List<String> MODIFIER_WORDS = List.of("重视", "注重", "看重", "主要", "重点");
    /**
     * 纯场景词：已经记在 scene 字段里，不该再当关键词。
     * 只收不含商品信息的词（"咖啡""运动"能提示品类，留在关键词里）。
     */
    private static final List<String> SCENE_ONLY_WORDS = List.of(
            "通勤", "上班", "地铁", "办公", "工作", "出差", "旅行", "健身");

    static {
        SCENES.put("通勤", "通勤");
        SCENES.put("上班", "通勤");
        SCENES.put("地铁", "通勤");
        SCENES.put("办公", "办公");
        SCENES.put("工作", "办公");
        SCENES.put("学习", "学习");
        SCENES.put("自习", "学习");
        SCENES.put("宿舍", "宿舍");
        SCENES.put("居家", "居家");
        SCENES.put("卧室", "卧室");
        SCENES.put("客厅", "客厅");
        SCENES.put("出差", "出差");
        SCENES.put("旅行", "旅行");
        SCENES.put("运动", "运动");
        SCENES.put("健身", "运动");
        SCENES.put("送礼", "送礼");
        SCENES.put("礼物", "送礼");
        SCENES.put("咖啡", "咖啡");
    }

    private final NlQueryParser queryParser;

    public RequirementAgent(NlQueryParser queryParser) {
        this.queryParser = queryParser;
    }

    /**
     * @param missing         缺失项，非空表示需要先追问
     * @param clarifyQuestion 一次只问一个最关键的问题
     */
    public record Requirement(BigDecimal budgetMin, BigDecimal budgetMax, String keyword, Long categoryId,
                              String brand, String scene, String space, List<String> preferences,
                              Integer quantity, boolean bundle, boolean personalize, boolean wantCart,
                              boolean wantOrder, boolean payNow, boolean complete,
                              List<String> missing, String clarifyQuestion, String source) {

        public boolean hasProductSignal() {
            // 空间也算信号："推荐个放床头的"可以按空间收敛，不必再追问买什么
            return keyword != null || categoryId != null || brand != null || !preferences.isEmpty()
                    || space != null;
        }
    }

    public Requirement understand(String message) {
        NlQueryParser.Outcome outcome = queryParser.parse(message);
        NlSearchResponse.Resolved resolved = outcome.resolved();
        String text = NlQueryParser.normalize(message);

        boolean personalize = containsAny(text, PERSONALIZE_WORDS);
        boolean bundle = containsAny(text, BUNDLE_WORDS);
        boolean wantCart = containsAny(text, CART_WORDS);
        boolean wantOrder = containsAny(text, ORDER_WORDS);
        boolean payNow = containsAny(text, "支付", "付款", "付钱", "一起付");

        List<String> preferences = PREFERENCES.stream().filter(text::contains).toList();
        String scene = SCENES.entrySet().stream().filter(entry -> text.contains(entry.getKey()))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        String space = extractSpace(text);
        Integer quantity = extractQuantity(text);

        Requirement partial = new Requirement(resolved.minPrice(), resolved.maxPrice(),
                cleanKeyword(resolved.keyword(), space, scene),
                resolved.categoryId(), resolved.brand(), scene, space, preferences, quantity, bundle,
                personalize, wantCart, wantOrder, payNow, true, List.of(), null, outcome.source());

        List<String> missing = new ArrayList<>();
        String clarify = null;
        if (!partial.hasProductSignal() && !personalize && !bundle) {
            missing.add("品类/用途");
            clarify = wantOrder || wantCart
                    ? "要下单哪件商品？可以说商品名，或让我先按预算推荐几款再选。"
                    : "你想买哪一类商品？告诉我用途或场景也可以，比如“通勤用的降噪耳机”。";
        } else if (!partial.hasProductSignal() && !personalize && bundle) {
            // "帮我配一套"没有主件，搭配无从谈起
            missing.add("主商品");
            clarify = "想搭配哪件主商品？比如“降噪耳机 + 通勤配件”，我先确定主件再补搭配。";
        }
        return new Requirement(partial.budgetMin(), partial.budgetMax(), partial.keyword(), partial.categoryId(),
                partial.brand(), partial.scene(), partial.space(), partial.preferences(), partial.quantity(),
                partial.bundle(), partial.personalize(), partial.wantCart(), partial.wantOrder(),
                partial.payNow(), missing.isEmpty(), List.copyOf(missing), clarify, outcome.source());
    }

    /** 只由预算/区间词或模糊表达组成的残留不构成品类，清掉后仍不足两字即视为没给商品信号。 */
    private String cleanKeyword(String keyword, String space, String scene) {
        if (keyword == null) return null;
        String cleaned = keyword;
        for (String word : EMPTY_KEYWORDS) cleaned = cleaned.replace(word, " ");
        for (String word : MODIFIER_WORDS) cleaned = cleaned.replace(word, " ");
        // 空间词已经单独记在 space 里，再留在关键词会变成 LIKE '桌面' 把候选锁成 1 件
        if (space != null) {
            cleaned = cleaned.replace(space, " ");
            for (String word : SPACE_WORDS) cleaned = cleaned.replace(word, " ");
        }
        // 场景词同理："通勤"留在关键词会命中"轻旅通勤双肩包"，把耳机类需求带成背包
        if (scene != null) {
            for (String word : SCENE_ONLY_WORDS) cleaned = cleaned.replace(word, " ");
        }
        StringBuilder kept = new StringBuilder();
        for (String token : cleaned.split("\\s+")) {
            if (token.isBlank() || FUZZY_TOKENS.contains(token)) continue;
            // 指令词常与量词粘连（"搭配一套""然后下单"），按包含判定才能整段剔除
            if (INSTRUCTION_TOKENS.stream().anyMatch(token::contains)) continue;
            if (token.length() == 1 && !SINGLE_CHAR_CATEGORIES.contains(token)) continue;
            kept.append(token).append(' ');
        }
        String result = kept.toString().trim();
        return result.length() >= 2 ? result : null;
    }

    private String extractSpace(String text) {        Matcher matcher = SPACE.matcher(text);
        if (matcher.find()) return matcher.group(1) + "㎡";
        return SPACE_WORDS.stream().filter(text::contains).findFirst().orElse(null);
    }

    private Integer extractQuantity(String text) {
        Matcher matcher = QUANTITY.matcher(text);
        if (!matcher.find()) return null;
        int quantity = Integer.parseInt(matcher.group(1));
        return quantity >= 1 && quantity <= 50 ? quantity : null;
    }

    private boolean containsAny(String text, List<String> words) {
        return words.stream().anyMatch(text::contains);
    }

    private boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) return true;
        }
        return false;
    }
}
