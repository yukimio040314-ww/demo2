package com.example.mall.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 收藏与足迹的展示视图：都带商品快照与可购买标记。 */
public final class InterestViews {
    private InterestViews() { }

    /** 收藏项；商品下架或售罄时 available=false，但条目保留。 */
    public record Favorite(Long productId, String name, String brand, String mainImage, BigDecimal price,
                           Integer stock, boolean available, LocalDateTime createdAt) { }

    /** 足迹项；按 lastViewedAt 倒序展示。 */
    public record Footprint(Long productId, String name, String brand, String mainImage, BigDecimal price,
                            Integer stock, boolean available, Integer viewCount, LocalDateTime lastViewedAt) { }
}
