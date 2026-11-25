package com.example.mall.mq;

import java.util.List;

public record OrderCreateCommand(String requestNo, Long userId, Long addressId, String remark,
                                 Long userCouponId, List<Item> items) {
    public record Item(Long productId, Integer quantity, Long cartItemId) { }
}
