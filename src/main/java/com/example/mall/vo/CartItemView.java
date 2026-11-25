package com.example.mall.vo;

import java.math.BigDecimal;

public record CartItemView(Long id, Long productId, String productName, String image, BigDecimal price, Integer quantity, Integer selected, Integer stock, BigDecimal subtotal) { }
