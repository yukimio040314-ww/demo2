package com.example.mall.service;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 意图识别：先看用户要的是"商品"还是"记录"，再细分。
 *
 * <p>原先按关键词首个子串命中直接返回，导致"推荐发货快的耳机"因为含"发货"被判成订单服务，
 * 用户要商品却拿到发货规则。这里把订单类词拆成强弱两档：<b>订单</b>是强记录信号，
 * <b>发货/物流/收货</b>是弱信号——只有整句没有商品诉求时才落到订单服务。</p>
 */
final class IntentClassifier {
    private IntentClassifier() {
    }

    /** 商品诉求：选品、预算、找货。刻意不含裸"买"，避免"订单买的东西"被误判成导购。 */
    private static final List<String> PRODUCT_WORDS = List.of(
            "推荐", "挑", "选一", "选个", "选款", "想买", "买个", "买一", "买台", "买件",
            "预算", "价位", "找一", "哪款");
    private static final List<String> PERSONAL_WORDS = List.of(
            "猜你喜欢", "个性化", "根据我的", "适合我");
    /** 价格口径词：没有品类词时也算在"要买东西"，用于知识库让位判断。 */
    private static final List<String> BUDGET_WORDS = List.of("预算", "以内", "以下", "左右");
    private static final List<String> COMPARE_WORDS = List.of(
            "比较", "对比", "区别", "哪个好", "怎么选", "选哪", "取舍", "二选一");
    /** "选两款/挑 3 款"带数量词，本质是让系统做取舍。 */
    private static final Pattern PICK_COUNT = Pattern.compile("(?:选|挑|来|要|拿)\\s*[两二三四2-4]\\s*[款项个]");

    static String classify(String message) {
        if (message == null) return "SHOPPING_GUIDE";
        String text = message.toLowerCase(Locale.ROOT);
        if (containsAny(text, "退款", "退货", "售后", "换货")) return "AFTER_SALE";
        // 下单是唯一带写能力的意图，但"怎么下单""下单规则"属于流程咨询
        boolean asksProcess = containsAny(text, "规则", "怎么", "如何", "能不能", "可以吗", "支持", "流程", "政策", "时效");
        if (!asksProcess && containsAny(text, "下单", "结算", "结账", "直接买", "帮我买", "拍下", "一键买")) return "CHECKOUT";
        // "订单"是强记录信号：出现即在问自己的单据，先于商品诉求
        if (containsAny(text, "订单")) return "ORDER_SERVICE";
        if (containsAny(text, PERSONAL_WORDS)) return "PERSONAL_RECOMMENDATION";
        if (containsAny(text, COMPARE_WORDS) || PICK_COUNT.matcher(text).find()) return "PRODUCT_COMPARE";
        if (containsAny(text, PRODUCT_WORDS)) return "SHOPPING_GUIDE";
        // 弱记录信号：用户没说想要什么商品时，才按订单/物流处理
        if (containsAny(text, "物流", "发货", "到哪", "收货")) return "ORDER_SERVICE";
        return "SHOPPING_GUIDE";
    }

    /**
     * 这句是不是在要商品（而不是问规则/查单据）。
     * 用于让知识库命中让位："推荐发货快的耳机"会命中"发货时效"，但用户要的是商品。
     */
    static boolean wantsProduct(String message) {
        if (message == null) return false;
        String text = message.toLowerCase(Locale.ROOT);
        return containsAny(text, PRODUCT_WORDS) || containsAny(text, PERSONAL_WORDS)
                || containsAny(text, COMPARE_WORDS) || containsAny(text, BUDGET_WORDS)
                || PICK_COUNT.matcher(text).find();
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }
}
