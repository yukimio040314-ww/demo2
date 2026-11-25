package com.example.mall.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class ProductCacheWarmup {
    private final ProductService productService;
    private final boolean enabled;

    public ProductCacheWarmup(ProductService productService, @Value("${mall.cache.product.warm-up:true}") boolean enabled) {
        this.productService = productService;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        if (!enabled) return;
        try {
            productService.warmUpDetails();
        } catch (RuntimeException ignored) {
        }
    }
}
