package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductSpec;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductSpecMapper;
import com.example.mall.vo.ProductCompareView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 结构化对比：对齐、缺失、判优方向与并列的处理。 */
class ProductSpecServiceTest {

    private ProductSpecMapper specMapper;
    private ProductMapper productMapper;
    private ProductSpecService service;

    @BeforeEach
    void setUp() {
        specMapper = Mockito.mock(ProductSpecMapper.class);
        productMapper = Mockito.mock(ProductMapper.class);
        service = new ProductSpecService(specMapper, productMapper);
    }

    private Product product(long id, String name, String price) {
        Product product = new Product();
        product.setId(id);
        product.setName(name);
        product.setBrand("QUIET AIR");
        product.setPrice(new BigDecimal(price));
        product.setStock(10);
        product.setStatus(1);
        return product;
    }

    private ProductSpec spec(long productId, String key, String value, String unit, String direction, int sortNo) {
        ProductSpec spec = new ProductSpec();
        spec.setProductId(productId);
        spec.setSpecKey(key);
        spec.setSpecValue(value);
        spec.setUnit(unit);
        spec.setCompareDirection(direction);
        spec.setSortNo(sortNo);
        return spec;
    }

    private void stub(List<ProductSpec> specs, Product... products) {
        Mockito.when(productMapper.selectBatchIds(Mockito.any())).thenReturn(List.of(products));
        Mockito.when(specMapper.selectList(Mockito.any())).thenReturn(specs);
    }

    @Test
    void alignsSpecsAndFlagsMissingCell() {
        stub(List.of(
                spec(1, "续航", "36", "小时", "HIGHER_BETTER", 10),
                spec(101, "续航", "8", "小时", "HIGHER_BETTER", 10),
                spec(102, "续航", "30", "小时", "HIGHER_BETTER", 10)
        ), product(1, "旗舰", "899"), product(101, "轻量", "299"), product(102, "头戴", "799"));

        ProductCompareView view = service.compare("1,101,102");

        assertEquals(1, view.specs().size());
        ProductCompareView.SpecRow row = view.specs().get(0);
        assertEquals("续航", row.key());
        assertTrue(row.diff());
        assertEquals(List.of(1L), row.bestProductIds());
        assertEquals(3, row.values().size());
        assertEquals("36", row.values().get(0).value());
    }

    @Test
    void marksMissingWhenProductLacksSpec() {
        stub(List.of(
                spec(1, "降噪深度", "42", "dB", "HIGHER_BETTER", 30),
                spec(101, "降噪深度", "25", "dB", "HIGHER_BETTER", 30)
        ), product(1, "旗舰", "899"), product(101, "轻量", "299"), product(102, "头戴", "799"));

        ProductCompareView view = service.compare("1,101,102");
        ProductCompareView.SpecCell missing = view.specs().get(0).values().get(2);

        assertTrue(missing.missing());
        assertNull(missing.value());
    }

    @Test
    void doesNotMarkDiffWhenAllValuesEqual() {
        stub(List.of(
                spec(1, "佩戴方式", "入耳式", null, "NONE", 50),
                spec(101, "佩戴方式", "入耳式", null, "NONE", 50)
        ), product(1, "旗舰", "899"), product(101, "轻量", "299"));

        ProductCompareView.SpecRow row = service.compare("1,101").specs().get(0);

        assertFalse(row.diff());
        assertTrue(row.bestProductIds().isEmpty());
    }

    @Test
    void picksLowestForLowerBetter() {
        stub(List.of(
                spec(1, "重量", "250", "g", "LOWER_BETTER", 20),
                spec(101, "重量", "4.5", "g", "LOWER_BETTER", 20)
        ), product(1, "头戴", "799"), product(101, "轻量", "299"));

        assertEquals(List.of(101L), service.compare("1,101").specs().get(0).bestProductIds());
    }

    @Test
    void neverPicksBestWhenDirectionIsNone() {
        stub(List.of(
                spec(1, "重量", "5.2", "g", "NONE", 20),
                spec(101, "重量", "250", "g", "NONE", 20)
        ), product(1, "旗舰", "899"), product(101, "头戴", "799"));

        ProductCompareView.SpecRow row = service.compare("1,101").specs().get(0);

        assertTrue(row.diff());
        assertTrue(row.bestProductIds().isEmpty(), "NONE 方向不应判定优劣");
    }

    @Test
    void returnsAllWinnersOnTie() {
        stub(List.of(
                spec(1, "蓝牙版本", "5.3", null, "HIGHER_BETTER", 40),
                spec(101, "蓝牙版本", "5.2", null, "HIGHER_BETTER", 40),
                spec(102, "蓝牙版本", "5.3", null, "HIGHER_BETTER", 40)
        ), product(1, "旗舰", "899"), product(101, "轻量", "299"), product(102, "头戴", "799"));

        assertEquals(List.of(1L, 102L), service.compare("1,101,102").specs().get(0).bestProductIds());
    }

    @Test
    void ignoresUnparsableValueWhenJudging() {
        stub(List.of(
                spec(1, "快充", "10 分钟充 5 小时", null, "HIGHER_BETTER", 60),
                spec(101, "快充", "10 分钟充 2 小时", null, "HIGHER_BETTER", 60)
        ), product(1, "旗舰", "899"), product(101, "轻量", "299"));

        assertTrue(service.compare("1,101").specs().get(0).bestProductIds().isEmpty(),
                "文本型参数无法比较大小，不应判优");
    }

    @Test
    void rejectsInvalidSelection() {
        assertEquals(400, assertThrows(BusinessException.class, () -> service.compare("1")).getCode());
        assertEquals(400, assertThrows(BusinessException.class, () -> service.compare("1,2,3,4,5")).getCode());
        assertEquals(400, assertThrows(BusinessException.class, () -> service.compare("a,b")).getCode());
        assertEquals(400, assertThrows(BusinessException.class, () -> service.compare(" ")).getCode());
    }

    @Test
    void rejectsOfflineProduct() {
        Product offline = product(9, "已下架", "100");
        offline.setStatus(0);
        Mockito.when(productMapper.selectBatchIds(Mockito.any())).thenReturn(List.of(offline, product(1, "旗舰", "899")));
        Mockito.when(specMapper.selectList(Mockito.any())).thenReturn(List.of());

        assertEquals(404, assertThrows(BusinessException.class, () -> service.compare("9,1")).getCode());
    }

    @Test
    void describeMarksMissingAndNonComparable() {
        stub(List.of(
                spec(1, "续航", "36", "小时", "HIGHER_BETTER", 10),
                spec(101, "续航", "8", "小时", "HIGHER_BETTER", 10),
                spec(1, "重量", "5.2", "g", "NONE", 20),
                spec(101, "重量", "250", "g", "NONE", 20)
        ), product(1, "旗舰", "899"), product(101, "轻量", "299"));

        String text = service.describe("1,101");

        assertTrue(text.contains("A = 旗舰（¥899）"));
        assertTrue(text.contains("36（最优）"));
        assertTrue(text.contains("仅展示，不参与判优"));
    }
}
