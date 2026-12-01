package com.example.mall.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntentClassifierTest {

    @Test
    void productRequestWinsOverShippingWord() {
        // 回归：这句曾因含"发货"被判成订单服务，结果不推荐商品只答发货规则
        assertEquals("SHOPPING_GUIDE", IntentClassifier.classify("推荐发货快的耳机"));
    }

    @Test
    void orderWordStillRoutesToService() {
        assertEquals("ORDER_SERVICE", IntentClassifier.classify("我的订单发货了吗"));
        assertEquals("ORDER_SERVICE", IntentClassifier.classify("看看我的订单"));
    }

    @Test
    void weakShippingWordAloneIsOrderService() {
        assertEquals("ORDER_SERVICE", IntentClassifier.classify("发货到哪了"));
    }

    @Test
    void countsPickAsCompare() {
        assertEquals("PRODUCT_COMPARE", IntentClassifier.classify("选3款咖啡机"));
        assertEquals("PRODUCT_COMPARE", IntentClassifier.classify("帮我挑3款咖啡机"));
        assertEquals("PRODUCT_COMPARE", IntentClassifier.classify("这两款耳机哪个好"));
    }

    @Test
    void checkoutBeatsShoppingButNotProcessQuestion() {
        assertEquals("CHECKOUT", IntentClassifier.classify("帮我买降噪耳机"));
        assertEquals("SHOPPING_GUIDE", IntentClassifier.classify("下单流程是什么"));
    }

    @Test
    void afterSaleAndPersonalIntent() {
        assertEquals("AFTER_SALE", IntentClassifier.classify("这耳机能退货吗"));
        assertEquals("PERSONAL_RECOMMENDATION", IntentClassifier.classify("根据我的浏览推荐点东西"));
    }

    @Test
    void productDemandIsRecognizedForKnowledgeGate() {
        // 含"发货"但在要商品：知识库命中要为此让位
        assertTrue(IntentClassifier.wantsProduct("推荐发货快的耳机"));
        assertTrue(IntentClassifier.wantsProduct("500以内的降噪耳机"));
        // 规则问法不该被当成商品诉求
        assertFalse(IntentClassifier.wantsProduct("退货政策是什么"));
        assertFalse(IntentClassifier.wantsProduct("优惠券怎么用"));
    }

    @Test
    void bareCategoryFallsBackToShopping() {
        assertEquals("SHOPPING_GUIDE", IntentClassifier.classify("500以内的降噪耳机"));
    }
}
