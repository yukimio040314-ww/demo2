package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.dto.TradeRequests;
import com.example.mall.entity.TradeOrder;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.LogisticsService;
import com.example.mall.service.OrderService;
import com.example.mall.vo.LogisticsView;
import com.example.mall.vo.OrderPreview;
import com.example.mall.vo.OrderView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class OrderController {
    private final OrderService orderService;
    private final LogisticsService logisticsService;
    public OrderController(OrderService orderService, LogisticsService logisticsService) { this.orderService = orderService; this.logisticsService = logisticsService; }
    @PostMapping public Result<TradeOrder> create(@Valid @RequestBody TradeRequests.OrderCreate request) { return Result.success(orderService.create(UserContext.userId(), request)); }
    @PostMapping("/from-cart") public Result<TradeOrder> createFromCart(@Valid @RequestBody TradeRequests.CartOrderCreate request) { return Result.success(orderService.createFromCart(UserContext.userId(), request)); }
    /** 购物车结算试算：返回原价、优惠、应付与可用券，金额全部由服务端计算 */
    @GetMapping("/preview/from-cart") public Result<OrderPreview> preview(@RequestParam(required = false) Long userCouponId) { return Result.success(orderService.previewFromCart(UserContext.userId(), userCouponId)); }
    @GetMapping public Result<PageResult<TradeOrder>> page(@RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "10") int size,
                                                          @RequestParam(required = false) String status) {
        return Result.success(orderService.page(UserContext.userId(), page, size, status));
    }
    /** 页签角标用：各状态单量，避免为了显示数量而下发全部订单。 */
    @GetMapping("/summary") public Result<java.util.Map<String, Long>> summary() { return Result.success(orderService.statusCounts(UserContext.userId())); }
    @GetMapping("/{id}") public Result<OrderView> detail(@PathVariable Long id) { return Result.success(orderService.detail(UserContext.userId(), id)); }
    /** 物流：只返回真实节点，未发货时 data 为 null，前端按"待发货"展示。 */
    @GetMapping("/{id}/logistics") public Result<LogisticsView> logistics(@PathVariable Long id) { return Result.success(logisticsService.view(UserContext.userId(), id)); }
    @PostMapping("/{id}/cancel") public Result<Void> cancel(@PathVariable Long id) { orderService.cancel(UserContext.userId(), id); return Result.success(); }
    @PostMapping("/{id}/confirm") public Result<Void> confirm(@PathVariable Long id) { orderService.confirm(UserContext.userId(), id); return Result.success(); }
}