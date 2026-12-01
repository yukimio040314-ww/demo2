package com.example.mall.service;

import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import dev.langchain4j.model.chat.ChatLanguageModel;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;

class ShoppingAgentsTest {
    private ProductMapper productMapper;
    private ProductReviewMapper reviewMapper;
    private SearchAgent searchAgent;
    private CompareAgent compareAgent;
    private RequirementAgent.Requirement requirement;
    private Product rated;
    private Product unrated;

    @BeforeEach
    void setUp() {
        // LambdaQueryWrapper 需要实体元数据，纯单元测试没有 MyBatis 上下文
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Product.class);
        productMapper = Mockito.mock(ProductMapper.class);
        reviewMapper = Mockito.mock(ProductReviewMapper.class);
        FootprintService footprintService = Mockito.mock(FootprintService.class);
        Mockito.when(footprintService.preferredIds(anyLong(), anyInt())).thenReturn(List.of());
        searchAgent = new SearchAgent(productMapper, reviewMapper, footprintService);
        compareAgent = new CompareAgent(Mockito.mock(ProductSpecService.class));

        rated = product(1L, "X100 降噪耳机", "299.00", 10, 120);
        unrated = product(2L, "Y200 降噪耳机", "249.00", 10, 300);
        // 批量口碑只返回有评价的商品，没返回的按"暂无评价"处理
        ProductReviewMapper.ProductRating rating = new ProductReviewMapper.ProductRating();
        rating.setProductId(1L);
        rating.setAverage(new BigDecimal("4.8"));
        rating.setTotal(10L);
        Mockito.when(reviewMapper.ratingOf(any())).thenReturn(List.of(rating));
        Mockito.when(productMapper.selectList(any())).thenReturn(List.of(rated, unrated));

        requirement = new RequirementAgent.Requirement(null, new BigDecimal("500"), "降噪耳机", null, null,
                "通勤", null, List.of("降噪"), 1, false, false, false, true, false, true,
                List.of(), null, "RULE");
    }

    @Test
    void ranksByRatingAndExplainsWhy() {
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        assertEquals(2, result.candidates().size());
        // 评分 4.8 的排在只有销量的前面
        assertEquals(1L, result.candidates().get(0).id());
        assertTrue(result.candidates().get(0).reason().contains("评分 4.8"));
        assertTrue(result.candidates().get(0).reason().contains("降噪"));
        // 没评价的如实写"暂无评价"，不按 0 分处理成差评
        assertTrue(result.candidates().get(1).reason().contains("暂无评价"));
        assertEquals(0, result.candidates().get(1).reviewCount());
        // 口碑只查一次，不随候选数量增长
        Mockito.verify(reviewMapper, Mockito.times(1)).ratingOf(any());
    }

    @Test
    void relaxesKeywordWhenNothingMatches() {
        Mockito.when(productMapper.selectList(any()))
                .thenReturn(List.of())
                .thenReturn(List.of(rated));
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        assertTrue(result.relaxed());
        assertEquals(1, result.candidates().size());
        assertTrue(result.filter().contains("已放宽关键词"));
    }

    @Test
    void compareFallsBackToTemplateWithoutModel() {
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        CompareAgent.Decision decision = compareAgent.decide("500 以内通勤耳机", requirement,
                result.candidates(), null, null, new AnswerFactGuard());
        assertFalse(decision.modelUsed());
        assertTrue(decision.narrative().contains("X100 降噪耳机"));
        assertTrue(decision.narrative().contains("299"));
        assertTrue(decision.tradeoff().contains("Y200"));
    }

    @Test
    void compareRejectsHallucinatedAmountFromModel() {
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        ChatLanguageModel model = Mockito.mock(ChatLanguageModel.class);
        Mockito.when(model.generate(anyString())).thenReturn("优先看「X100 降噪耳机」，现在只要 ¥9999。");
        CompareAgent.Decision decision = compareAgent.decide("500 以内通勤耳机", requirement,
                result.candidates(), model, "需求={{REQUIREMENT}} 候选={{CANDIDATES}} 参数={{SPECS}}",
                new AnswerFactGuard());
        assertFalse(decision.modelUsed());
        // 被拦下的模型回答要能被上层看到，否则"模型答错率"永远统计不到
        assertTrue(decision.modelRejected());
        assertFalse(decision.narrative().contains("9999"));
        assertTrue(decision.narrative().contains("299"));
    }

    @Test
    void compareUsesModelWhenAnswerIsGrounded() {
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        ChatLanguageModel model = Mockito.mock(ChatLanguageModel.class);
        Mockito.when(model.generate(anyString())).thenReturn("优先看「X100 降噪耳机」（¥299），评分 4.8，且命中降噪需求。");
        CompareAgent.Decision decision = compareAgent.decide("500 以内通勤耳机", requirement,
                result.candidates(), model, "{{REQUIREMENT}}|{{CANDIDATES}}|{{SPECS}}",
                new AnswerFactGuard());
        assertTrue(decision.modelUsed());
        assertTrue(decision.narrative().contains("X100"));
    }

    @Test
    void compareUsesSpecsEvenWhenModelIsOff() {
        ProductSpecService specService = Mockito.mock(ProductSpecService.class);
        com.example.mall.vo.ProductCompareView view = new com.example.mall.vo.ProductCompareView(
                List.of(), List.of(new com.example.mall.vo.ProductCompareView.SpecRow("续航", "小时",
                        "HIGHER_BETTER", true, List.of(1L), List.of(
                        new com.example.mall.vo.ProductCompareView.SpecCell(1L, "30", false),
                        new com.example.mall.vo.ProductCompareView.SpecCell(2L, "20", false)))));
        Mockito.when(specService.compare(anyString())).thenReturn(view);
        Mockito.when(specService.describe(view)).thenReturn("续航（小时）：A=30（最优），B=20");
        CompareAgent agent = new CompareAgent(specService);
        SearchAgent.Result result = searchAgent.search(requirement, 7L);

        CompareAgent.Decision decision = agent.decide("500 以内通勤耳机", requirement,
                result.candidates(), null, null, new AnswerFactGuard());

        assertFalse(decision.modelUsed());
        // 模型关闭时规格差异仍要出现在理由里：这是"按规格比较"的兜底路径
        assertTrue(decision.narrative().contains("规格上"));
        assertTrue(decision.narrative().contains("续航"));
        // 单位必须带上，否则"36"看不出是小时还是分贝
        assertTrue(decision.narrative().contains("30小时"));
        // 不用 A/B 编号，直接写"推荐款/另一款"，用户不必再对编号表
        assertTrue(decision.narrative().contains("推荐款 30小时"));
        assertTrue(decision.narrative().contains("另一款 20小时"));
        assertFalse(decision.narrative().contains("参数并不是每项最强"));
    }

    @Test
    void explainsRankingWhenRecommendedItemLosesOnSpecs() {
        ProductSpecService specService = Mockito.mock(ProductSpecService.class);
        // 推荐款是 1L（评分更高），但续航这一项 2L 更强
        com.example.mall.vo.ProductCompareView view = new com.example.mall.vo.ProductCompareView(
                List.of(), List.of(new com.example.mall.vo.ProductCompareView.SpecRow("续航", "小时",
                        "HIGHER_BETTER", true, List.of(2L), List.of(
                        new com.example.mall.vo.ProductCompareView.SpecCell(1L, "20", false),
                        new com.example.mall.vo.ProductCompareView.SpecCell(2L, "30", false)))));
        Mockito.when(specService.compare(anyString())).thenReturn(view);
        Mockito.when(specService.describe(view)).thenReturn("续航（小时）：A=20，B=30（最优）");
        CompareAgent agent = new CompareAgent(specService);
        SearchAgent.Result result = searchAgent.search(requirement, 7L);

        CompareAgent.Decision decision = agent.decide("500 以内通勤耳机", requirement,
                result.candidates(), null, null, new AnswerFactGuard());

        // 推荐与规格结论相反时，必须说明排序依据是销量与评价，避免自相矛盾
        assertTrue(decision.narrative().contains("另一款 30小时 更优"));
        assertTrue(decision.narrative().contains("参数并不是每项最强"));
    }

    @Test
    void compareOmitsSpecSentenceWhenNoSpecData() {
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        CompareAgent.Decision decision = compareAgent.decide("500 以内通勤耳机", requirement,
                result.candidates(), null, null, new AnswerFactGuard());
        // 没有规格数据时不能留半句"规格上："，否则用户看到的是残缺结论
        assertFalse(decision.narrative().contains("规格上"));
    }

    @Test
    void narrowsBySpaceOnlyWhenTwoOrMoreMatch() {
        Product lamp = product(1L, "晨光桌面台灯", "159.00", 10, 2100);
        Product nightLamp = product(2L, "床头小夜灯", "99.00", 10, 800);
        Product earphone = product(3L, "X100 降噪耳机", "299.00", 10, 120);
        Mockito.when(productMapper.selectList(any())).thenReturn(List.of(lamp, nightLamp, earphone));
        RequirementAgent.Requirement bySpace = new RequirementAgent.Requirement(null, new BigDecimal("500"),
                null, null, null, null, "床头", List.of(), null, false, false, false, false, false, true,
                List.of(), null, "RULE");

        SearchAgent.Result result = searchAgent.search(bySpace, 7L);

        // 床头命中台灯与小夜灯 2 件，耳机被收敛掉
        assertEquals(2, result.candidates().size());
        assertTrue(result.candidates().stream().noneMatch(candidate -> candidate.id() == 3L));
        assertTrue(result.filter().contains("空间 床头"));
    }

    @Test
    void spaceDoesNotNarrowWhenOnlyOneMatch() {
        Product lamp = product(1L, "晨光桌面台灯", "159.00", 10, 2100);
        Product earphone = product(3L, "X100 降噪耳机", "299.00", 10, 120);
        Mockito.when(productMapper.selectList(any())).thenReturn(List.of(lamp, earphone));
        RequirementAgent.Requirement bySpace = new RequirementAgent.Requirement(null, new BigDecimal("500"),
                null, null, null, null, "大空间", List.of(), null, false, false, false, false, false, true,
                List.of(), null, "RULE");

        SearchAgent.Result result = searchAgent.search(bySpace, 7L);

        // 只命中 1 件时不收敛，避免把候选集误杀成唯一一件
        assertEquals(2, result.candidates().size());
    }

    @Test
    void saysSpecsAreMissingInsteadOfStayingSilent() {
        SearchAgent.Result result = searchAgent.search(requirement, 7L);
        CompareAgent.Decision decision = compareAgent.decide("500 以内通勤耳机", requirement,
                result.candidates(), null, null, new AnswerFactGuard());
        assertFalse(decision.narrative().contains("规格上"));
        assertTrue(decision.narrative().contains("暂无可对比的结构化参数"));
    }

    @Test
    void skipsSpecRowsThatOneCandidateDoesNotHave() {
        ProductSpecService specService = Mockito.mock(ProductSpecService.class);
        // 2L 缺"水箱容量"：说明两者不同品类，这一行不能拿来比较
        com.example.mall.vo.ProductCompareView view = new com.example.mall.vo.ProductCompareView(
                List.of(), List.of(new com.example.mall.vo.ProductCompareView.SpecRow("水箱容量", "ml",
                        "HIGHER_BETTER", true, List.of(1L), List.of(
                        new com.example.mall.vo.ProductCompareView.SpecCell(1L, "80", false),
                        new com.example.mall.vo.ProductCompareView.SpecCell(2L, null, true)))));
        Mockito.when(specService.compare(anyString())).thenReturn(view);
        Mockito.when(specService.describe(view)).thenReturn("水箱容量（ml）：A=80（最优），B=暂无数据");
        CompareAgent agent = new CompareAgent(specService);
        SearchAgent.Result result = searchAgent.search(requirement, 7L);

        CompareAgent.Decision decision = agent.decide("500 以内通勤耳机", requirement,
                result.candidates(), null, null, new AnswerFactGuard());

        assertFalse(decision.narrative().contains("水箱容量"));
        assertTrue(decision.narrative().contains("暂无可对比的结构化参数"));
    }

    @Test
    void doesNotClaimBudgetWhenUserGaveNone() {
        RequirementAgent.Requirement noBudget = new RequirementAgent.Requirement(null, null, "降噪耳机",
                null, null, null, null, List.of(), null, false, false, false, false, false, true,
                List.of(), null, "RULE");
        SearchAgent.Result result = searchAgent.search(noBudget, 7L);

        CompareAgent.Decision decision = compareAgent.decide("推荐个降噪耳机", noBudget,
                result.candidates(), null, null, new AnswerFactGuard());

        // 用户没说预算，就不能出现"在你给的范围内"或任何预算字样
        assertFalse(decision.narrative().contains("在你给的范围内"));
        assertFalse(decision.narrative().contains("预算"));
        assertTrue(decision.narrative().contains("综合排序第一"));
    }

    @Test
    void onlyNamesPreferencesThatActuallyMatch() {
        rated.setDescription("X100 降噪耳机 支持主动降噪");
        RequirementAgent.Requirement twoPrefs = new RequirementAgent.Requirement(null, new BigDecimal("500"),
                "降噪耳机", null, null, "通勤", null, List.of("降噪", "续航"), null, false, false, false, false,
                false, true, List.of(), null, "RULE");
        SearchAgent.Result result = searchAgent.search(twoPrefs, 7L);

        CompareAgent.Decision decision = compareAgent.decide("500 以内降噪续航耳机", twoPrefs,
                result.candidates(), null, null, new AnswerFactGuard());

        // 描述里只有"降噪"，不能把用户说的"续航"也算成对得上
        assertTrue(decision.narrative().contains("描述里能对上「降噪」"));
        assertFalse(decision.narrative().contains("续航"));
    }

    private Product product(Long id, String name, String price, int stock, int sales) {
        Product product = new Product();
        product.setId(id);
        product.setName(name);
        product.setBrand("XLAB");
        product.setDescription(name + " 支持主动降噪与长续航");
        product.setPrice(new BigDecimal(price));
        product.setStock(stock);
        product.setSales(sales);
        product.setStatus(1);
        product.setSellerId(100L);
        product.setCategoryId(10L);
        return product;
    }
}
