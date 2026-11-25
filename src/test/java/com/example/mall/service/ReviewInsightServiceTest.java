package com.example.mall.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductReview;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import com.example.mall.vo.ReviewViews;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

class ReviewInsightServiceTest {
    private ProductReviewMapper reviewMapper;
    private ProductMapper productMapper;
    private ReviewInsightService service;

    @BeforeEach
    void setUp() {
        // LambdaQueryWrapper 需要实体元数据，纯单元测试没有 MyBatis 上下文
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ProductReview.class);
        reviewMapper = Mockito.mock(ProductReviewMapper.class);
        productMapper = Mockito.mock(ProductMapper.class);
        service = new ReviewInsightService(reviewMapper, productMapper);
        Mockito.when(productMapper.selectById(1L)).thenReturn(new Product());
    }

    @Test
    void separatesProsAndConsAndSortsByMentions() {
        Mockito.when(reviewMapper.selectList(any())).thenReturn(List.of(
                review(5, "音质很好，续航也够用"),
                review(4, "音质不错，戴一天不夹耳"),
                review(4, "续航扎实，性价比高"),
                review(1, "快递太慢了，包装也压扁了"),
                review(2, "续航虚标，客服还不回复"),
                review(3, "一般般，说不上好也说不上差")));

        ReviewViews.Insight insight = service.insight(1L);

        assertEquals(6, insight.analyzed());
        // 好评里音质 2 条、续航 2 条（差评那条续航不计入好评），并列时按词表顺序
        assertEquals("音质", insight.pros().get(0).label());
        assertEquals(2, insight.pros().get(0).mentions());
        assertEquals("续航", insight.pros().get(1).label());
        assertEquals(2, insight.pros().get(1).mentions());
        assertEquals("佩戴", insight.pros().get(2).label());
        // 差评只从 1–2 星里聚，3 星不参与；同一要点可以同时出现在两侧（有人夸续航、有人嫌虚标），
        // 这里如实呈现而不是互相抵消，只取前 3 个，所以"客服售后"被挤出
        assertEquals(List.of("物流", "包装", "续航"), insight.cons().stream().map(ReviewViews.Topic::label).toList());
        assertTrue(insight.summary().contains("好评集中在「音质」「续航」「佩戴」"));
        assertTrue(insight.summary().contains("好评 3 条、差评 2 条"));
    }

    @Test
    void sameReviewCountsOncePerTopic() {
        // 一条评价里同时出现"音质""声音""低频"，只算一次
        Mockito.when(reviewMapper.selectList(any())).thenReturn(List.of(review(5, "音质好，声音干净，低频下潜够")));

        ReviewViews.Insight insight = service.insight(1L);

        assertEquals(1, insight.pros().size());
        assertEquals(1, insight.pros().get(0).mentions());
        assertEquals("音质", insight.pros().get(0).label());
    }

    @Test
    void noReviewsStillReturnsReadableText() {
        Mockito.when(reviewMapper.selectList(any())).thenReturn(List.of());

        ReviewViews.Insight insight = service.insight(1L);

        assertEquals(0, insight.analyzed());
        assertEquals(0, insight.pros().size());
        assertEquals(0, insight.cons().size());
        assertTrue(insight.summary().contains("暂无可见评价"));
    }

    @Test
    void quoteIsTruncatedAndWhitespaceCollapsed() {
        String longContent = "音质很好\n\n  但是  包装盒有褶皱，外箱也压扁了，希望商家改进一下包装方式，谢谢";
        Mockito.when(reviewMapper.selectList(any())).thenReturn(List.of(review(4, longContent)));

        ReviewViews.Insight insight = service.insight(1L);

        String quote = insight.pros().get(0).quote();
        assertEquals(37, quote.length());
        assertTrue(quote.endsWith("…"));
        assertTrue(quote.contains("音质很好 但是 包装盒"));
    }

    @Test
    void missingProductRejected() {
        BusinessException exception = assertThrows(BusinessException.class, () -> service.insight(999L));

        assertEquals(404, exception.getCode());
    }

    private ProductReview review(int rating, String content) {
        ProductReview review = new ProductReview();
        review.setRating(rating);
        review.setContent(content);
        review.setStatus("VISIBLE");
        return review;
    }
}
