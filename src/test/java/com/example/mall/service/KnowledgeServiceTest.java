package com.example.mall.service;

import com.example.mall.entity.KnowledgeArticle;
import com.example.mall.mapper.KnowledgeArticleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;

class KnowledgeServiceTest {
    private KnowledgeArticleMapper mapper;
    private KnowledgeService service;

    @BeforeEach
    void setUp() {
        mapper = Mockito.mock(KnowledgeArticleMapper.class);
        service = new KnowledgeService(mapper);
    }

    private KnowledgeArticle article(long id, String title, String content, String keywords, int priority, double score) {
        KnowledgeArticle item = new KnowledgeArticle();
        item.setId(id);
        item.setTitle(title);
        item.setCategory("退换");
        item.setContent(content);
        item.setKeywords(keywords);
        item.setStatus(1);
        item.setPriority(priority);
        item.setScore(score);
        item.setUpdatedAt(LocalDateTime.of(2026, 11, 10, 12, 0));
        return item;
    }

    @Test
    void detectsRuleQuestionAndReturnsCitation() {
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of(
                article(1L, "退货退款申请条件", "订单处于待发货、待收货或已完成状态时可申请退货退款", "退货 退款", 12, 1.9)));

        KnowledgeService.SearchResult result = service.search("退货要几天", 3);

        assertTrue(result.attempted());
        assertEquals(1, result.citations().size());
        assertEquals("退货退款申请条件", result.citations().get(0).title());
    }

    @Test
    void shoppingQueryNeverTouchesKnowledgeBase() {
        KnowledgeService.SearchResult result = service.search("帮我推荐 500 以内的耳机", 3);

        assertFalse(result.attempted(), "导购问题不应触发检索");
        assertTrue(result.citations().isEmpty());
        Mockito.verifyNoInteractions(mapper);
    }

    @Test
    void ngramFalsePositiveIsFilteredOut() {
        // “货到付款”会被 ngram 切成 bigram，可能命中内容里的“付款”，但原文并不支持这条规则
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of(
                article(2L, "订单状态说明", "待付款表示已下单未支付", "订单状态 待付款", 8, 2.0)));

        KnowledgeService.SearchResult result = service.search("你们支持货到付款吗", 3);

        assertTrue(result.attempted(), "仍应判定为规则问题，让模型明说未查到");
        assertTrue(result.citations().isEmpty(), "原文不含关键词时必须丢弃，不能拿待付款顶替");
    }

    @Test
    void titleHitOutranksContentHit() {
        KnowledgeArticle contentOnly = article(1L, "售后常见问题", "退货可以联系客服处理", "售后", 0, 1.0);
        KnowledgeArticle titleHit = article(2L, "退货退款申请条件", "订单状态符合时可申请", "退货", 0, 0.9);
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of(contentOnly, titleHit));

        List<com.example.mall.vo.KnowledgeCitation> citations = service.search("退货怎么办", 3).citations();

        assertEquals(2, citations.size());
        assertEquals(2L, citations.get(0).articleId(), "标题命中应排在仅正文命中之前");
    }

    @Test
    void longerKeywordWinsOverItsParts() {
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of(
                article(1L, "退货退款申请条件", "退货退款需要满足订单状态", "退货 退款", 0, 1.0)));

        service.search("退货退款要什么条件", 3);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        Mockito.verify(mapper).searchAllKeywords(query.capture(), anyInt());
        assertEquals("+退货退款", query.getValue(), "命中长词后不再重复保留被包含的短词");
    }

    @Test
    void fallsBackToLikeWhenFulltextMisses() {
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of());
        Mockito.when(mapper.searchAnyKeyword(anyString(), anyInt())).thenReturn(List.of());
        Mockito.when(mapper.searchLike(anyList(), anyInt())).thenReturn(List.of(
                article(3L, "优惠券叠加规则", "一笔订单只能使用一张优惠券", "券 叠加", 12, 0)));

        KnowledgeService.SearchResult result = service.search("券能叠加吗", 3);

        assertTrue(result.hit(), "全文检索失败时应由 LIKE 兜底");
        assertEquals("优惠券叠加规则", result.citations().get(0).title());
    }

    @Test
    void snippetIsTruncatedOnSentenceBoundary() {
        String longContent = "第一条规则内容足够长用于测试截断行为。".repeat(30);
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of(
                article(4L, "退款到账时间", longContent, "退款 到账", 15, 4.0)));

        String snippet = service.search("退款多久到账", 3).citations().get(0).snippet();

        assertTrue(snippet.length() <= 301, "摘要应截断到 300 字左右，实际 " + snippet.length());
        assertTrue(snippet.endsWith("。") || snippet.endsWith("…"));
    }

    @Test
    void renderNumbersCitationsForPrompt() {
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of(
                article(1L, "退货退款申请条件", "订单状态符合时可申请", "退货", 0, 1.0),
                article(2L, "退款到账时间", "退货退款审核通过后按原支付渠道退回", "退款", 0, 0.8)));

        String text = service.render(service.search("退货退款", 3).citations());

        assertTrue(text.contains("[资料1]"));
        assertTrue(text.contains("[资料2]"));
        assertTrue(text.contains("更新于 2026-11-10"));
    }

    @Test
    void blankQuestionDoesNotSearch() {
        assertFalse(service.search("   ", 3).attempted());
        assertFalse(service.search(null, 3).attempted());
        Mockito.verifyNoInteractions(mapper);
    }

    @Test
    void fallsBackToLikeAfterBothFulltextMisses() {
        Mockito.when(mapper.searchAllKeywords(anyString(), anyInt())).thenReturn(List.of());
        Mockito.when(mapper.searchAnyKeyword(anyString(), anyInt())).thenReturn(List.of());
        Mockito.when(mapper.searchLike(anyList(), anyInt())).thenReturn(List.of());

        KnowledgeService.SearchResult result = service.search("发票", 3);

        assertTrue(result.attempted());
        assertFalse(result.hit());
        Mockito.verify(mapper).searchAnyKeyword(anyString(), anyInt());
        Mockito.verify(mapper).searchLike(anyList(), anyInt());
    }
}
