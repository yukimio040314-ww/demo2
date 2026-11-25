package com.example.mall.service;

import com.example.mall.mapper.ProductCategoryMapper;
import com.example.mall.mapper.ProductMapper;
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

class RequirementAgentTest {
    private RequirementAgent agent;

    @BeforeEach
    void setUp() {
        ProductCategoryMapper categoryMapper = Mockito.mock(ProductCategoryMapper.class);
        ProductMapper productMapper = Mockito.mock(ProductMapper.class);
        Mockito.when(categoryMapper.selectList(any())).thenReturn(List.of());
        Mockito.when(productMapper.selectList(any())).thenReturn(List.of());
        // 关闭模型：测试只验证确定性规则层，线上模型只负责补空缺
        NlQueryParser parser = new NlQueryParser(categoryMapper, productMapper, false, "",
                "https://api.deepseek.com", "deepseek-chat", 500);
        agent = new RequirementAgent(parser);
    }

    @Test
    void extractsBudgetSceneAndPreference() {
        RequirementAgent.Requirement requirement = agent.understand("500 元以内通勤用的降噪耳机，2 件");
        assertEquals(new BigDecimal("500"), requirement.budgetMax());
        assertEquals("通勤", requirement.scene());
        assertTrue(requirement.preferences().contains("降噪"));
        assertEquals(2, requirement.quantity());
        assertTrue(requirement.complete());
        assertTrue(requirement.hasProductSignal());
    }

    @Test
    void spaceWordIsRemovedFromKeywordAndCountsAsSignal() {
        RequirementAgent.Requirement requirement = agent.understand("推荐个放床头的");
        assertEquals("床头", requirement.space());
        // 空间已单独记录，再当关键词会把候选锁成"名字里含床头"的一件
        assertNull(requirement.keyword());
        assertTrue(requirement.hasProductSignal());
        assertTrue(requirement.complete());
    }

    @Test
    void extractsSpaceForHomeScenes() {
        RequirementAgent.Requirement requirement = agent.understand("20 平米的卧室想放个氛围灯");
        assertEquals("20㎡", requirement.space());
        assertEquals("卧室", requirement.scene());
        assertTrue(requirement.complete());
    }

    @Test
    void asksForCategoryWhenMessageHasNoProductSignal() {
        RequirementAgent.Requirement requirement = agent.understand("想买个礼物送人");
        assertFalse(requirement.complete());
        assertEquals(List.of("品类/用途"), requirement.missing());
        assertNotNull(requirement.clarifyQuestion());
        assertTrue(requirement.clarifyQuestion().contains("哪一类商品"));
    }

    @Test
    void budgetAloneIsNotEnoughToRecommend() {
        RequirementAgent.Requirement requirement = agent.understand("预算 300 以内");
        assertEquals(new BigDecimal("300"), requirement.budgetMax());
        assertFalse(requirement.complete());
    }

    @Test
    void detectsBundleAndCheckoutIntent() {
        RequirementAgent.Requirement bundle = agent.understand("帮我搭配一套 800 以内的通勤装备");
        assertTrue(bundle.bundle());
        assertTrue(bundle.complete());

        RequirementAgent.Requirement order = agent.understand("把降噪耳机下单，一起支付");
        assertTrue(order.wantOrder());
        assertTrue(order.payNow());
        assertTrue(order.complete());
    }

    @Test
    void asksWhenIntentIsVague() {
        RequirementAgent.Requirement requirement = agent.understand("想买点东西，还没想好");
        assertFalse(requirement.complete());
        assertNull(requirement.keyword());
        assertTrue(requirement.clarifyQuestion().contains("哪一类商品"));
    }

    @Test
    void personalizeSkipsClarification() {
        RequirementAgent.Requirement requirement = agent.understand("根据我的偏好推荐");
        assertTrue(requirement.personalize());
        assertTrue(requirement.complete());
        assertNull(requirement.clarifyQuestion());
    }
}
