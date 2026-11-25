package com.example.mall.service;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 回答事实校验：模型回复里出现的金额、库存、订单号必须能在事实数据中找到。
 *
 * <p>提示词只是软约束，模型仍可能把 799 说成 699、把别人的订单号当成当前用户的。
 * 这里在生成之后做硬校验：从事实文本与用户输入抽取允许值，再扫描回复，越界即判定为幻觉，
 * 由调用方决定降级还是仅标注。</p>
 */
@Component
public class AnswerFactGuard {
    private static final Pattern MONEY_PREFIX = Pattern.compile("[¥￥]\\s*(\\d{1,7}(?:\\.\\d{1,2})?)");
    private static final Pattern MONEY_SUFFIX = Pattern.compile("(\\d{1,7}(?:\\.\\d{1,2})?)\\s*元");
    private static final Pattern STOCK = Pattern.compile("(?:库存|仅剩|剩余)\\s*(\\d{1,5})\\s*件");
    private static final Pattern ORDER_NO = Pattern.compile("(\\d{14}[0-9a-fA-F]{8})");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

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
        return List.copyOf(issues);
    }

    /**
     * 允许值 = 事实与用户输入中的数值，以及它们的两两之和。
     * 加入求和是为了放行"两件共 598 元"这类由单价推出的合法合计，避免误判。
     */
    private Set<String> allowedValues(String facts, String message) {
        List<BigDecimal> values = numbers(facts + "\n" + message);
        Set<String> allowed = new HashSet<>();
        allowed.add("0");
        for (int i = 0; i < values.size(); i++) {
            allowed.add(key(values.get(i)));
            for (int j = i; j < values.size(); j++) allowed.add(key(values.get(i).add(values.get(j))));
        }
        return allowed;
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
