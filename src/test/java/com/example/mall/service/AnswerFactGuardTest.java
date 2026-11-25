package com.example.mall.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerFactGuardTest {
    private final AnswerFactGuard guard = new AnswerFactGuard();
    private static final String FACTS = "商品ID=1，名称=降噪耳机，价格=¥299.0，库存=20，销量=5";

    @Test
    void acceptsMoneyAndStockFromFacts() {
        assertTrue(guard.check("这款降噪耳机 ¥299，库存 20 件。", FACTS, "推荐耳机").isEmpty());
    }

    @Test
    void rejectsMoneyOutsideFacts() {
        List<String> issues = guard.check("这款只要 ¥199，库存 20 件。", FACTS, "推荐耳机");
        assertEquals(1, issues.size());
        assertTrue(issues.get(0).contains("199"));
    }

    @Test
    void acceptsBudgetMentionedByUser() {
        assertTrue(guard.check("800 元以内有两款可选。", FACTS, "预算 800 元").isEmpty());
    }

    @Test
    void acceptsSumOfUnitPrices() {
        // 299 × 2 = 598 由单价推出，属于合法合计，不能当成幻觉
        assertTrue(guard.check("买两件共 598 元。", FACTS, "来两件").isEmpty());
    }

    @Test
    void rejectsStockOutsideFacts() {
        List<String> issues = guard.check("这款库存 99 件，手慢无。", FACTS, "还有货吗");
        assertEquals(1, issues.size());
        assertTrue(issues.get(0).contains("库存"));
    }

    @Test
    void rejectsOrderNoNotInFacts() {
        List<String> issues = guard.check("订单 20260101120000abcdef12 已发货。", FACTS, "我的订单");
        assertEquals(1, issues.size());
        assertTrue(issues.get(0).contains("不属于当前用户"));
    }

    @Test
    void acceptsOrderNoInFacts() {
        String facts = "订单20260101120000abcdef12：状态=SHIPPED，金额=¥299.0";
        assertTrue(guard.check("订单 20260101120000abcdef12 已发货。", facts, "我的订单").isEmpty());
    }

    @Test
    void ignoresNumbersThatAreNotFacts() {
        // "3 款""2 天"不是金额/库存/订单号，不应触发降级
        assertTrue(guard.check("共 3 款可选，顺丰 2 天送达。", FACTS, "推荐耳机").isEmpty());
    }

    @Test
    void blankReplyPasses() {
        assertTrue(guard.check("  ", FACTS, "推荐耳机").isEmpty());
    }
}
