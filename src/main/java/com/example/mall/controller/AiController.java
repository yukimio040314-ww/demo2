package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.AiRequest;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.AgentActionService;
import com.example.mall.service.AgentCheckoutService;
import com.example.mall.service.AiShoppingService;
import com.example.mall.vo.AgentActionView;
import com.example.mall.vo.AgentOrderView;
import com.example.mall.vo.AiChatResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/ai")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class AiController {
    private final AiShoppingService aiShoppingService;
    private final AgentActionService actionService;
    private final AgentCheckoutService checkoutService;

    public AiController(AiShoppingService aiShoppingService, AgentActionService actionService,
                        AgentCheckoutService checkoutService) {
        this.aiShoppingService = aiShoppingService;
        this.actionService = actionService;
        this.checkoutService = checkoutService;
    }

    @PostMapping("/chat")
    public Result<AiChatResponse> chat(@Valid @RequestBody AiRequest request) {
        return Result.success(aiShoppingService.chat(UserContext.userId(), request.conversationId(), request.message()));
    }

    @GetMapping("/recommendations")
    public Result<List<Product>> recommendations() { return Result.success(aiShoppingService.recommendations(UserContext.userId())); }

    /** 确认执行 Agent 生成的加购草稿；token 一次性，重复确认返回 409。 */
    @PostMapping("/actions/{token}/confirm")
    public Result<AgentActionView> confirm(@PathVariable String token) {
        return Result.success(actionService.toView(actionService.confirm(UserContext.userId(), token)));
    }

    @DeleteMapping("/actions/{token}")
    public Result<Void> cancel(@PathVariable String token) {
        actionService.cancel(UserContext.userId(), token);
        return Result.success();
    }

    /**
     * 确认下单草稿并创建订单。payNow 只在本次请求生效，用于"确认下单"与"一键下单并支付"两个按钮；
     * 支付失败不会回滚已创建的订单，响应里会说明下一步。
     */
    @PostMapping("/orders/{token}/confirm")
    public Result<AgentOrderView> confirmOrder(@PathVariable String token,
                                               @RequestParam(defaultValue = "false") boolean payNow) {
        AgentCheckoutService.Result result = checkoutService.confirm(UserContext.userId(), token, payNow);
        TradeOrder order = result.order();
        return Result.success(new AgentOrderView(order.getOrderNo(), order.getId(), order.getStatus(),
                order.getPaymentStatus(), order.getTotalAmount(), result.paid(), result.message()));
    }

    @DeleteMapping("/orders/{token}")
    public Result<Void> cancelOrder(@PathVariable String token) {
        checkoutService.cancel(UserContext.userId(), token);
        return Result.success();
    }
}
