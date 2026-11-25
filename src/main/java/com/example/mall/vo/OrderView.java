package com.example.mall.vo;

import com.example.mall.entity.OrderItem;
import com.example.mall.entity.TradeOrder;
import java.util.List;

public record OrderView(TradeOrder order, List<OrderItem> items) { }
