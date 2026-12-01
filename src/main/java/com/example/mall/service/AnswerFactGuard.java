package com.example.mall.service;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 回答事实校验：模型回复里出现的金额、库存、订单号必须能在事实数据中找到。
 *
 * <p>提示词只是软约束，模型仍可能把 799 说成 699、把别人的订单号当成当前用户的。
 * 这里在生成之后做硬校验：从事实文本与用户输入抽取允许值，再扫描回复，越界即判定为幻觉，
 * 由调用方决定降级还是仅标注。</p>
 *
 * <p>两处刻意收紧：</p>
 * <ol>
 *   <li>金额白名单包含"单价 × 1~50 件"，否则"3 件共 897 元"这种合法合计会被误判；</li>
 *   <li>一句话只提到一款商品时，若金额等于另一款的价格，判为价格错配——全局白名单抓不到这种张冠李戴。</li>
 * </ol>
 */
@Component
public class AnswerFactGuard {
    private static final Pattern MONEY_PREFIX = Pattern.compile("[¥￥]\\s*(\\d{1,7}(?:\\.\\d{1,2})?)");
    private static final Pattern MONEY_SUFFIX = Pattern.compile("(\\d{1,7}(?:\\.\\d{1,2})?)\\s*元");
    private static final Pattern STOCK = Pattern.compile("(?:库存|仅剩|剩余)\\s*(\\d{1,5})\\s*件");
    private static final Pattern ORDER_NO = Pattern.compile("(\\d{14}[0-9a-fA-F]{8})");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    /** 事实里的商品行：商品ID=1，名称=X，价格=¥299.0，… */
    private static final Pattern FACT_PRODUCT = Pattern.compile("商品ID=\\d+，名称=([^，]+)，价格=¥([\\d.]+)");
    /** 单次下单最多 50 件，与业务上限一致。 */
    private static final int MAX_QUANTITY = 50;
    /**
     * 没有数据支撑的判断类措辞。它们不带数字，事实校验抓不到，因此只做标注、不阻断，
     * 避免把"更适合通勤"这类正常推荐语也判成幻觉。
     */
    private static final List<String> JUDGEMENTS = List.of(
            "更适合", "最适合", "最合适", "更值得", "最值得", "性价比最高", "保证", "绝对", "一定能", "闭眼买");

    /** 返回越界项的描述；空列表表示回答与事实一致。 */
    public List<String> check(String reply, String facts, String message) {
        if (reply == null || reply.isBlank()) return List.of();
        Set<String> allowed = allowedValues(facts, message);
        Set<String> issues = new LinkedHashSet<>();
        for (String value : collect(MONEY_PREFIX, reply)) {
            if (!allowed.contains(key(value))) issues.add("金额 " + value + " 元不在事实数据中");
        }
        for (String value : collect(MONEY_SUFFIX, reply)) {
            if (!allowed.contains(key(value))) issues.add("金额 " + value + " 元不在事实数据中");
        }
        for (String value : collect(STOCK, reply)) {
            if (!allowed.contains(key(value))) issues.add("库存 " + value + " 件不在事实数据中");
        }
        for (String value : collect(ORDER_NO, reply)) {
            if (!facts.contains(value)) issues.add("订单号 " + value + " 不属于当前用户");
        }
        issues.addAll(crossAttribution(reply, facts));
        return List.copyOf(issues);
    }

    /** 回复里出现的判断类措辞；由调用方决定是否提示，不影响 factTrusted。 */
    public List<String> unverified(String reply) {
        if (reply == null || reply.isBlank()) return List.of();
        return JUDGEMENTS.stream().filter(reply::contains).distinct().toList();
    }

    /**
     * 允许值 = 事实与用户输入中的数值，它们的两两之和，以及"事实里出现的金额 × 1~50 件"。
     * 求和放行"两件共 598 元"，乘法放行"3 件共 897 元"，避免把合法合计误判成幻觉。
     */
    private Set<String> allowedValues(String facts, String message) {
        List<BigDecimal> values = numbers(facts + "\n" + message);
        Set<String> allowed = new HashSet<>();
        allowed.add("0");
        for (int i = 0; i < values.size(); i++) {
            allowed.add(key(values.get(i)));
            for (int j = i; j < values.size(); j++) allowed.add(key(values.get(i).add(values.get(j))));
        }
        for (BigDecimal price : moneyValues(facts)) {
            for (int quantity = 2; quantity <= MAX_QUANTITY; quantity++) {
                allowed.add(key(price.multiply(BigDecimal.valueOf(quantity))));
            }
        }
        return allowed;
    }

    /**
     * 一句话只提到一款商品时，若其中的金额是另一款商品的价格，判定为张冠李戴。
     * 只报"正好等于别款价格"的情况，折扣价与合计价不在此列，避免误伤。
     */
    private List<String> crossAttribution(String reply, String facts) {
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        Matcher matcher = FACT_PRODUCT.matcher(facts);
        while (matcher.find()) {
            try {
                prices.put(matcher.group(1).trim(), new BigDecimal(matcher.group(2)));
            } catch (NumberFormatException ignored) {
                // 事实格式异常时不参与交叉校验
            }
        }
        if (prices.size() < 2) return List.of();
        List<String> issues = new ArrayList<>();
        for (String sentence : reply.split("[。！？\\n]")) {
            List<String> named = prices.keySet().stream().filter(sentence::contains).toList();
            if (named.size() != 1) continue;
            String owner = named.get(0);
            BigDecimal ownPrice = prices.get(owner);
            Set<String> amounts = new LinkedHashSet<>();
            amounts.addAll(collect(MONEY_PREFIX, sentence));
            amounts.addAll(collect(MONEY_SUFFIX, sentence));
            for (String amount : amounts) {
                BigDecimal value;
                try {
                    value = new BigDecimal(amount);
                } catch (NumberFormatException exception) {
                    continue;
                }
                if (belongsTo(value, ownPrice)) continue;
                for (Map.Entry<String, BigDecimal> other : prices.entrySet()) {
                    if (!other.getKey().equals(owner) && value.compareTo(other.getValue()) == 0) {
                        issues.add("「" + other.getKey() + "」的价格 " + amount + " 元被写给了「" + owner + "」");
                        break;
                    }
                }
            }
        }
        return issues;
    }

    /** 金额等于该商品单价，或等于单价 × 整数件数，都算归属正确。 */
    private boolean belongsTo(BigDecimal amount, BigDecimal price) {
        if (price == null || price.signum() <= 0) return true;
        if (amount.compareTo(price) == 0) return true;
        BigDecimal[] division = amount.divideAndRemainder(price);
        return division[1].signum() == 0 && division[0].signum() > 0
                && division[0].compareTo(BigDecimal.valueOf(MAX_QUANTITY)) <= 0;
    }

    /** 事实里以 ¥/元 标注的金额，用于推导"件数合计"。 */
    private List<BigDecimal> moneyValues(String facts) {
        List<BigDecimal> values = new ArrayList<>();
        for (Pattern pattern : List.of(MONEY_PREFIX, MONEY_SUFFIX)) {
            for (String value : collect(pattern, facts)) {
                try {
                    values.add(new BigDecimal(value));
                } catch (NumberFormatException ignored) {
                    // 忽略异常数值
                }
            }
        }
        return values;
    }

    private List<BigDecimal> numbers(String text) {
        List<BigDecimal> values = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) {
            try {
                values.add(new BigDecimal(matcher.group()));
            } catch (NumberFormatException ignored) {
                // 超长数字串直接忽略，不参与白名单
            }
        }
        return values;
    }

    private List<String> collect(Pattern pattern, String text) {
        List<String> values = new ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) values.add(matcher.group(1));
        return values;
    }

    /** 统一数值形态：299、299.0、299.00 视为同一个值。 */
    private String key(String value) {
        try {
            return key(new BigDecimal(value));
        } catch (NumberFormatException exception) {
            return value;
        }
    }

    private String key(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
