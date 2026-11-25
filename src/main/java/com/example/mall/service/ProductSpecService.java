package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductSpec;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductSpecMapper;
import com.example.mall.vo.ProductCompareView;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Service
public class ProductSpecService {
    /** 一次对比的商品数量上限：超过后表格宽度失控，且演示场景用不到。 */
    private static final int MAX_COMPARE = 4;
    private static final int MIN_COMPARE = 2;

    private final ProductSpecMapper specMapper;
    private final ProductMapper productMapper;

    public ProductSpecService(ProductSpecMapper specMapper, ProductMapper productMapper) {
        this.specMapper = specMapper;
        this.productMapper = productMapper;
    }

    public List<ProductSpec> listByProduct(Long productId) {
        requireOnSale(List.of(productId));
        return specMapper.selectList(new LambdaQueryWrapper<ProductSpec>()
                .eq(ProductSpec::getProductId, productId)
                .orderByAsc(ProductSpec::getSortNo)
                .orderByAsc(ProductSpec::getId));
    }

    /** ids 为逗号分隔的商品 ID，顺序即前端展示顺序。 */
    public ProductCompareView compare(String rawIds) {
        List<Long> ids = parseIds(rawIds);
        List<Product> products = requireOnSale(ids);

        List<ProductSpec> specs = specMapper.selectList(new LambdaQueryWrapper<ProductSpec>()
                .in(ProductSpec::getProductId, ids)
                .orderByAsc(ProductSpec::getSortNo)
                .orderByAsc(ProductSpec::getId));

        // key -> productId -> spec，缺失自然表现为取不到
        Map<String, Map<Long, ProductSpec>> indexed = new LinkedHashMap<>();
        for (ProductSpec spec : specs) {
            indexed.computeIfAbsent(spec.getSpecKey(), key -> new LinkedHashMap<>())
                    .put(spec.getProductId(), spec);
        }

        List<ProductCompareView.SpecRow> rows = new ArrayList<>();
        for (Map.Entry<String, Map<Long, ProductSpec>> entry : indexed.entrySet()) {
            Map<Long, ProductSpec> byProduct = entry.getValue();
            List<ProductCompareView.SpecCell> cells = new ArrayList<>();
            LinkedHashSet<String> distinct = new LinkedHashSet<>();
            for (Long id : ids) {
                ProductSpec spec = byProduct.get(id);
                boolean missing = spec == null || spec.getSpecValue() == null || spec.getSpecValue().isBlank();
                cells.add(new ProductCompareView.SpecCell(id, missing ? null : spec.getSpecValue(), missing));
                if (!missing) distinct.add(spec.getSpecValue().trim());
            }
            ProductSpec sample = byProduct.values().stream().findFirst().orElse(null);
            String direction = sample == null || sample.getCompareDirection() == null
                    ? "NONE" : sample.getCompareDirection();
            String unit = sample == null ? null : sample.getUnit();
            boolean diff = distinct.size() > 1;
            List<Long> best = diff ? bestOf(direction, byProduct, ids) : List.of();
            rows.add(new ProductCompareView.SpecRow(entry.getKey(), unit, direction, diff, best, cells));
        }

        List<ProductCompareView.ProductBrief> briefs = products.stream()
                .map(product -> new ProductCompareView.ProductBrief(product.getId(), product.getName(),
                        product.getBrand(), product.getPrice(), product.getStock()))
                .toList();
        return new ProductCompareView(briefs, rows);
    }

    /**
     * 渲染成给模型与兜底回复共用的紧凑文本：每个商品先编号，参数值再按编号对齐，
     * 避免模型把值错配到别的商品上。
     */
    public String describe(String rawIds) {
        return describe(compare(rawIds));
    }

    /** 复用已算好的对比结果，避免同一轮重复查库。 */
    public String describe(ProductCompareView view) {
        StringBuilder text = new StringBuilder();
        char label = 'A';
        for (ProductCompareView.ProductBrief brief : view.products()) {
            text.append(label++).append(" = ").append(brief.name())
                    .append("（¥").append(brief.price()).append("）\n");
        }
        for (ProductCompareView.SpecRow row : view.specs()) {
            text.append(row.key());
            if (row.unit() != null && !row.unit().isBlank()) text.append("（").append(row.unit()).append("）");
            text.append("：");
            List<String> parts = new ArrayList<>();
            char cellLabel = 'A';
            for (ProductCompareView.SpecCell cell : row.values()) {
                String value = cell.missing() ? "暂无数据" : cell.value();
                if (row.bestProductIds().contains(cell.productId())) value = value + "（最优）";
                parts.add(cellLabel++ + "=" + value);
            }
            text.append(String.join("，", parts));
            if ("NONE".equals(row.direction())) text.append("〔仅展示，不参与判优〕");
            text.append("\n");
        }
        return text.toString().trim();
    }

    /** 按方向选出最优；数值无法解析或方向为 NONE 时返回空列表（不可判优）。 */
    private List<Long> bestOf(String direction, Map<Long, ProductSpec> byProduct, List<Long> ids) {
        if (!"HIGHER_BETTER".equals(direction) && !"LOWER_BETTER".equals(direction)) return List.of();
        BigDecimal best = null;
        List<Long> winners = new ArrayList<>();
        for (Long id : ids) {
            ProductSpec spec = byProduct.get(id);
            BigDecimal value = spec == null ? null : toNumber(spec.getSpecValue());
            if (value == null) continue;
            int cmp = best == null ? 1 : value.compareTo(best);
            if (best == null || ("HIGHER_BETTER".equals(direction) && cmp > 0)
                    || ("LOWER_BETTER".equals(direction) && cmp < 0)) {
                best = value;
                winners = new ArrayList<>();
                winners.add(id);
            } else if (cmp == 0) {
                winners.add(id);
            }
        }
        return winners;
    }

    private BigDecimal toNumber(String raw) {
        if (raw == null) return null;
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException exception) {
            // 文本型参数（如"10 分钟充 5 小时"）无法参与大小比较
            return null;
        }
    }

    private List<Long> parseIds(String rawIds) {
        if (rawIds == null || rawIds.isBlank()) throw new BusinessException("请提供要对比的商品");
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (String piece : rawIds.split(",")) {
            String text = piece.trim();
            if (text.isEmpty()) continue;
            try {
                ids.add(Long.parseLong(text));
            } catch (NumberFormatException exception) {
                throw new BusinessException("商品 ID 格式不正确");
            }
        }
        if (ids.size() < MIN_COMPARE) throw new BusinessException("至少选择 2 件商品对比");
        if (ids.size() > MAX_COMPARE) throw new BusinessException("一次最多对比 " + MAX_COMPARE + " 件商品");
        return new ArrayList<>(ids);
    }

    /** 校验存在且在售，返回顺序与入参一致。 */
    private List<Product> requireOnSale(List<Long> ids) {
        List<Product> products = productMapper.selectBatchIds(ids);
        Map<Long, Product> byId = new LinkedHashMap<>();
        for (Product product : products) {
            if (product.getStatus() != null && product.getStatus() == 1) byId.put(product.getId(), product);
        }
        List<Product> ordered = new ArrayList<>();
        for (Long id : ids) {
            Product product = byId.get(id);
            if (product == null) throw new BusinessException(404, "商品不存在或已下架：" + id);
            ordered.add(product);
        }
        return ordered;
    }
}
