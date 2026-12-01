package com.example.mall.service;

import com.example.mall.entity.Product;
import com.example.mall.vo.AgentActionView;
import com.example.mall.vo.AgentStageView;
import dev.langchain4j.model.chat.ChatLanguageModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

class ShoppingPipelineTest {
    private RequirementAgent requirementAgent;
    private SearchAgent searchAgent;
    private CompareAgent compareAgent;
    private ServiceAgent serviceAgent;
    private ShoppingPipeline pipeline;
    private KnowledgeService.SearchResult knowledge;
    private SearchAgent.Candidate candidate;

    @BeforeEach
    void setUp() {
        requirementAgent = Mockito.mock(RequirementAgent.class);
        searchAgent = Mockito.mock(SearchAgent.class);
        compareAgent = Mockito.mock(CompareAgent.class);
        serviceAgent = Mockito.mock(ServiceAgent.class);
        pipeline = new ShoppingPipeline(requirementAgent, searchAgent, compareAgent, serviceAgent,
                new AnswerFactGuard());
        knowledge = new KnowledgeService.SearchResult(List.of(), false);

        Product product = new Product();
        product.setId(1L);
        product.setName("X100 降噪耳机");
        product.setPrice(new BigDecimal("299.00"));
        product.setStock(10);
        product.setSales(120);
        product.setStatus(1);
        candidate = new SearchAgent.Candidate(product, new BigDecimal("4.8"), 10, 0.9, "评分 4.8（10 条）");
    }

    @Test
    void asksBeforeSearchingWhenRequirementIsIncomplete() {
        Mockito.when(requirementAgent.understand(anyString())).thenReturn(requirement(false, false));

        ShoppingPipeline.Outcome outcome = pipeline.shopping(7L, "想买个礼物", "SHOPPING_GUIDE",
                knowledge, null, null);

        assertTrue(outcome.reply().contains("哪一类商品"));
        Mockito.verifyNoInteractions(searchAgent, compareAgent, serviceAgent);
        assertEquals(4, outcome.stages().size());
        assertTrue(stage(outcome, "SEARCH").skipped());
        assertTrue(stage(outcome, "REQUIREMENT").summary().contains("已追问"));
    }

    @Test
    void skipsServiceWhenUserOnlyAsksForAdvice() {
        mockHappyPath(false);
        Mockito.when(requirementAgent.understand(anyString())).thenReturn(requirement(true, false));

        ShoppingPipeline.Outcome outcome = pipeline.shopping(7L, "500 以内的通勤耳机", "SHOPPING_GUIDE",
                knowledge, null, null);

        assertTrue(outcome.reply().contains("优先看"));
        assertTrue(outcome.reply().contains("加入购物车"));
        assertNull(outcome.action());
        assertFalse(stage(outcome, "COMPARE").skipped());
        assertTrue(stage(outcome, "SERVICE").skipped());
        Mockito.verifyNoInteractions(serviceAgent);
    }

    @Test
    void runsServiceAgentWhenUserWantsCheckout() {
        mockHappyPath(true);
        Mockito.when(requirementAgent.understand(anyString())).thenReturn(requirement(true, true));
        Mockito.when(serviceAgent.bundle(any(), any())).thenReturn(new ServiceAgent.Bundle(
                List.of(new ServiceAgent.BundleItem(1L, "X100 降噪耳机", new BigDecimal("299.00"), "主件")),
                new BigDecimal("299.00"), "单件清单"));
        Mockito.when(serviceAgent.draft(any(), any(), any())).thenReturn(new ServiceAgent.DraftResult(
                new AgentActionView("token-1", "PLACE_ORDER", 1L, "X100 降噪耳机", 1,
                        new BigDecimal("299.00"), "确认后创建订单"),
                "ORDER", "已生成下单草稿"));

        ShoppingPipeline.Outcome outcome = pipeline.shopping(7L, "把降噪耳机下单", "CHECKOUT",
                knowledge, null, null);

        assertNotNull(outcome.action());
        assertEquals("PLACE_ORDER", outcome.action().type());
        assertTrue(outcome.reply().contains("已生成下单草稿"));
        assertFalse(stage(outcome, "SERVICE").skipped());
        assertEquals(List.of(1L), outcome.productIds());
    }

    @Test
    void returnsRelaxSuggestionWhenNothingFound() {
        Mockito.when(requirementAgent.understand(anyString())).thenReturn(requirement(true, false));
        Mockito.when(searchAgent.search(any(), any())).thenReturn(
                new SearchAgent.Result(List.of(), 0, "预算 ¥200 以内 · 关键词「机械键盘」", false));

        ShoppingPipeline.Outcome outcome = pipeline.shopping(7L, "200 以内的机械键盘", "SHOPPING_GUIDE",
                knowledge, null, null);

        assertTrue(outcome.reply().contains("没有找到"));
        assertTrue(outcome.reply().contains("放宽预算"));
        assertTrue(stage(outcome, "COMPARE").skipped());
        Mockito.verifyNoInteractions(compareAgent, serviceAgent);
    }

    @Test
    void servicePathOnlyRunsFourthStage() {
        Mockito.when(serviceAgent.answer(anyString(), anyString(), anyString(), any(), any(), any(), any()))
                .thenReturn(new ServiceAgent.Answer("我已为你查询最近订单：\n订单 A：待支付", false, false));

        ShoppingPipeline.Outcome outcome = pipeline.service("我的订单到哪了", "ORDER_SERVICE",
                "订单 A：待支付", knowledge, null, null);

        assertTrue(outcome.reply().contains("最近订单"));
        assertEquals(4, outcome.stages().size());
        assertTrue(stage(outcome, "REQUIREMENT").skipped());
        assertTrue(stage(outcome, "SEARCH").skipped());
        assertFalse(stage(outcome, "SERVICE").skipped());
        assertTrue(stage(outcome, "SERVICE").summary().contains("模板回答"));
    }

    private void mockHappyPath(boolean withBundle) {
        Mockito.when(searchAgent.search(any(), any())).thenReturn(
                new SearchAgent.Result(List.of(candidate), 1, "预算 ¥500 以内", false));
        Mockito.when(compareAgent.decide(anyString(), any(), any(), any(), any(), any()))
                .thenReturn(new CompareAgent.Decision(candidate, List.of(candidate), "",
                        "我建议优先看「X100 降噪耳机」（¥299.00）。", "次选贵 ¥50", false, false));
        if (withBundle) {
            Mockito.when(serviceAgent.bundle(any(), any())).thenReturn(new ServiceAgent.Bundle(
                    List.of(new ServiceAgent.BundleItem(1L, "X100 降噪耳机", new BigDecimal("299.00"), "主件")),
                    new BigDecimal("299.00"), "单件清单"));
        }
    }

    private AgentStageView stage(ShoppingPipeline.Outcome outcome, String name) {
        return outcome.stages().stream().filter(stage -> stage.name().equals(name)).findFirst().orElseThrow();
    }

    private RequirementAgent.Requirement requirement(boolean complete, boolean order) {
        return new RequirementAgent.Requirement(null, new BigDecimal("500"), "降噪耳机", null, null,
                "通勤", null, List.of("降噪"), 1, false, false, false, order, false,
                complete, complete ? List.of() : List.of("品类/用途"),
                complete ? null : "你想买哪一类商品？", "RULE");
    }
}
