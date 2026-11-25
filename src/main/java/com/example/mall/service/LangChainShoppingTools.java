package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.AgentActionView;
import com.example.mall.vo.AgentToolStep;
import com.example.mall.vo.CartItemView;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Agent 可调用的工具集。
 *
 * <p>每个方法都经 {@link #trace} 包裹，记录"调了什么、传了什么、耗时多久、是否失败"。
 * 写操作只生成草稿（加购 {@link #prepareAddToCart}、下单 {@link #prepareCheckout}），
 * 真正落库要用户在前端确认；模型全程拿不到金额计算和地址文本的写权限。</p>
 */
public class LangChainShoppingTools {
    private static final int RESULT_PREVIEW = 80;

    private final Long userId;
    private final ProductMapper productMapper;
    private final CartService cartService;
    private final OrderService orderService;
    private final ProductSpecService productSpecService;
    private final AgentActionService actionService;
    private final AgentCheckoutService checkoutService;
    private final List<AgentToolStep> steps = new ArrayList<>();
    private AgentActionView pending;

    public LangChainShoppingTools(Long userId, ProductMapper productMapper, CartService cartService,
                                  OrderService orderService, ProductSpecService productSpecService,
                                  AgentActionService actionService, AgentCheckoutService checkoutService) {
        this.userId = userId;
        this.productMapper = productMapper;
        this.cartService = cartService;
        this.orderService = orderService;
        this.productSpecService = productSpecService;
        this.actionService = actionService;
        this.checkoutService = checkoutService;
    }

    @Tool("检索当前在售且有库存的商品；只有用户明确提出商品需求时才调用")
    public String searchProducts(
            @P(value = "keyword", required = false) String keyword,
            @P(value = "maxPrice", required = false) BigDecimal maxPrice,
            @P(value = "categoryId", required = false) Long categoryId) {
        return trace("searchProducts", "keyword=" + keyword + ", maxPrice=" + maxPrice, () -> {
            LambdaQueryWrapper<Product> query = new LambdaQueryWrapper<Product>()
                    .select(Product::getId, Product::getName, Product::getBrand, Product::getDescription,
                            Product::getPrice, Product::getStock, Product::getSales)
                    .eq(Product::getStatus, 1).gt(Product::getStock, 0)
                    .and(keyword != null && !keyword.isBlank(), wrapper -> wrapper
                            .like(Product::getName, keyword).or().like(Product::getBrand, keyword)
                            .or().like(Product::getDescription, keyword))
                    .le(maxPrice != null, Product::getPrice, maxPrice)
                    .eq(categoryId != null, Product::getCategoryId, categoryId)
                    .orderByDesc(Product::getSales).last("LIMIT 5");
            List<Product> products = productMapper.selectList(query);
            if (products.isEmpty()) return "没有找到符合条件的在售商品。";
            return products.stream().map(product -> "商品ID=" + product.getId() + "，名称=" + product.getName()
                    + "，品牌=" + product.getBrand() + "，价格=¥" + product.getPrice()
                    + "，库存=" + product.getStock() + "，销量=" + product.getSales()
                    + "，描述=" + product.getDescription()).reduce((left, right) -> left + "\n" + right).orElse("");
        });
    }

    @Tool("逐项对比 2~4 件商品的结构化参数（续航、降噪深度、重量等）；用户要求比较、问区别、或让你帮忙二选一时调用。返回值已按参数名对齐")
    public String compareProducts(@P("productIds") List<Long> productIds) {
        return trace("compareProducts", "productIds=" + productIds, () -> {
            if (productIds == null || productIds.size() < 2) return "请至少提供 2 个要对比的商品 ID。";
            List<Long> ids = productIds.size() > 4 ? productIds.subList(0, 4) : productIds;
            String joined = ids.stream().map(String::valueOf).reduce((left, right) -> left + "," + right).orElse("");
            try {
                return productSpecService.describe(joined);
            } catch (BusinessException exception) {
                // 抛异常会中断整个模型调用，这里降级成可读文本让模型自己纠正
                return "无法完成对比：" + exception.getMessage();
            }
        });
    }

    @Tool("查看当前登录用户的购物车")
    public String viewCart() {
        return trace("viewCart", "", () -> {
            requireUser();
            List<CartItemView> items = cartService.list(userId);
            if (items.isEmpty()) return "当前购物车为空。";
            return items.stream().map(item -> "购物车项ID=" + item.id() + "，商品ID=" + item.productId()
                    + "，名称=" + item.productName() + "，数量=" + item.quantity()
                    + "，单价=¥" + item.price() + "，已选=" + (item.selected() == 1))
                    .reduce((left, right) -> left + "\n" + right).orElse("");
        });
    }

    @Tool("为加入购物车生成待确认草稿；用户明确要求加购时调用。本工具不会直接修改购物车，需用户在前端点击确认后才生效")
    public String prepareAddToCart(@P("productId") Long productId, @P("quantity") Integer quantity) {
        return trace("prepareAddToCart", "productId=" + productId + ", quantity=" + quantity, () -> {
            requireUser();
            AgentActionService.Draft draft = actionService.prepare(userId, productId, quantity);
            pending = actionService.toView(draft);
            return "已生成加购草稿：" + draft.productName() + " × " + draft.quantity()
                    + "，合计 ¥" + draft.amount() + "。尚未写入购物车，需用户点击确认后生效，10 分钟内有效。";
        });
    }

    @Tool("为单件商品生成待确认的下单草稿（收货地址、优惠券、应付金额均由服务端计算）。"
            + "仅当用户明确要求下单、直接购买、拍下时调用；不会直接创建订单，需用户在前端确认")
    public String prepareCheckout(@P("要下单的商品ID，必须来自 searchProducts 或工具事实中的商品ID") Long productId,
                                  @P(value = "购买数量，1~50；用户未说明时传 1", required = false) Integer quantity,
                                  @P(value = "收货地址ID，只有用户明确指定地址时才传；不传则使用默认地址", required = false) Long addressId,
                                  @P(value = "是否自动使用优惠最大的可用券，默认 true", required = false) Boolean useBestCoupon,
                                  @P(value = "是否在下单后立即完成演示支付；用户明确说一起付款时才传 true", required = false) Boolean payNow) {
        return trace("prepareCheckout", "productId=" + productId + ", quantity=" + quantity
                + ", addressId=" + addressId + ", payNow=" + payNow, () -> {
            requireUser();
            AgentCheckoutService.Draft draft = checkoutService.prepare(userId, productId,
                    quantity == null ? 1 : quantity, addressId,
                    useBestCoupon == null || useBestCoupon, Boolean.TRUE.equals(payNow));
            pending = checkoutService.toView(draft);
            return checkoutService.describe(draft);
        });
    }

    @Tool("为当前用户购物车里已勾选的商品生成待确认的下单草稿。用户说“结算购物车”“把购物车里的都买了”时调用；"
            + "不会直接创建订单，需用户在前端确认")
    public String prepareCartCheckout(@P(value = "收货地址ID，只有用户明确指定地址时才传；不传则使用默认地址", required = false) Long addressId,
                                      @P(value = "是否自动使用优惠最大的可用券，默认 true", required = false) Boolean useBestCoupon,
                                      @P(value = "是否在下单后立即完成演示支付；用户明确说一起付款时才传 true", required = false) Boolean payNow) {
        return trace("prepareCartCheckout", "addressId=" + addressId + ", payNow=" + payNow, () -> {
            requireUser();
            AgentCheckoutService.Draft draft = checkoutService.prepareFromCart(userId, addressId,
                    useBestCoupon == null || useBestCoupon, Boolean.TRUE.equals(payNow));
            pending = checkoutService.toView(draft);
            return checkoutService.describe(draft);
        });
    }

    @Tool("查询当前登录用户自己的订单；不能查询其他用户的订单")
    public String queryOrders(@P(value = "status", required = false) String status) {
        return trace("queryOrders", "status=" + status, () -> {
            requireUser();
            List<TradeOrder> orders = orderService.recent(userId, status, 10);
            if (orders.isEmpty()) return "没有找到符合条件的订单。";
            return orders.stream().map(order -> "订单号=" + order.getOrderNo() + "，状态=" + order.getStatus()
                    + "，支付状态=" + order.getPaymentStatus() + "，金额=¥" + order.getTotalAmount())
                    .reduce((left, right) -> left + "\n" + right).orElse("");
        });
    }

    /** 本轮对话的工具调用记录，顺序即执行顺序。 */
    public List<AgentToolStep> steps() {
        return List.copyOf(steps);
    }

    /** 本轮生成的待确认操作；没有则为 null。加购与下单共用同一返回结构，前端按 type 渲染卡片。 */
    public AgentActionView pendingAction() {
        return pending;
    }

    private String trace(String tool, String args, Supplier<String> body) {
        long start = System.currentTimeMillis();
        try {
            String result = body.get();
            steps.add(new AgentToolStep(tool, args, brief(result), System.currentTimeMillis() - start, true));
            return result;
        } catch (RuntimeException exception) {
            steps.add(new AgentToolStep(tool, args, exception.getMessage(), System.currentTimeMillis() - start, false));
            throw exception;
        }
    }

    private String brief(String result) {
        if (result == null || result.isBlank()) return "";
        String flat = result.replace('\n', ' ');
        return flat.length() <= RESULT_PREVIEW ? flat : flat.substring(0, RESULT_PREVIEW) + "…";
    }

    private void requireUser() {
        if (userId == null) throw new BusinessException(401, "请先登录");
    }
}
