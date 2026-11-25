package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.CartItem;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.UserAddress;
import com.example.mall.mapper.CartItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.UserAddressMapper;
import com.example.mall.mq.OrderCreateCommand;
import com.example.mall.vo.AgentActionView;
import com.example.mall.vo.OrderPreview;
import com.example.mall.vo.OrderView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Agent 下单的两段式执行：{@link #prepare} 只生成订单草稿，用户确认后 {@link #confirm} 才创建订单。
 *
 * <p>与加购草稿的区别是草稿里多了地址快照、券优惠、应付金额和 requestNo。模型能传的只有
 * 商品 ID、数量、地址 ID 和两个开关；金额、地址文本、券都由服务端计算与快照，模型拿到的
 * 只是一个一次性 token。确认时抢占删除 token，并重新核对价格、库存和券，避免用户在
 * "看到 299 元"之后被按 329 元扣款。</p>
 */
@Service
public class AgentCheckoutService {
    private static final Logger log = LoggerFactory.getLogger(AgentCheckoutService.class);
    private static final String KEY_PREFIX = "mall:agent:checkout:";
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final int MAX_LINES = 10;
    private static final int MAX_QUANTITY = 50;
    private static final BigDecimal MIN_PAYABLE = new BigDecimal("0.01");

    /** 草稿商品行：单价与金额是生成草稿时的快照，cartItemId 仅用于下单后清理购物车。 */
    public record Line(Long productId, String productName, Integer quantity, BigDecimal price,
                       BigDecimal amount, Long cartItemId) { }

    /** 下单入参：购物车结算带 cartItemId，搭配清单下单不带。 */
    public record Item(Long productId, Integer quantity, Long cartItemId) { }

    /** 写入 Redis 的草稿。字段全部可 JSON 序列化，避免依赖实体里的联表信息。 */
    public record Draft(String token, Long userId, Long addressId, String receiver, String phone, String addressText,
                        List<Line> items, BigDecimal originalAmount, BigDecimal discountAmount,
                        BigDecimal payableAmount, Long userCouponId, String couponName,
                        boolean payNow, String requestNo) { }

    /** 确认结果：订单本身、是否已完成支付、以及给用户看的下一步说明。 */
    public record Result(TradeOrder order, boolean paid, String message) { }

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ProductMapper productMapper;
    private final UserAddressMapper addressMapper;
    private final CartItemMapper cartItemMapper;
    private final CouponService couponService;
    private final OrderService orderService;
    private final PaymentService paymentService;
    private final UserBehaviorService behaviorService;
    private final boolean mockPayEnabled;

    public AgentCheckoutService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                                ProductMapper productMapper, UserAddressMapper addressMapper,
                                CartItemMapper cartItemMapper, CouponService couponService,
                                OrderService orderService, PaymentService paymentService,
                                UserBehaviorService behaviorService,
                                @Value("${mall.payment.mock-enabled:true}") boolean mockPayEnabled) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.productMapper = productMapper;
        this.addressMapper = addressMapper;
        this.cartItemMapper = cartItemMapper;
        this.couponService = couponService;
        this.orderService = orderService;
        this.paymentService = paymentService;
        this.behaviorService = behaviorService;
        this.mockPayEnabled = mockPayEnabled;
    }

    /** 单商品直接下单（用户在对话里点名了某件商品）。 */
    public Draft prepare(Long userId, Long productId, Integer quantity, Long addressId,
                         boolean useBestCoupon, boolean payNow) {
        if (productId == null) throw new BusinessException("请指定要下单的商品");
        return build(userId, List.of(new Item(productId, quantity, null)), addressId, useBestCoupon, payNow);
    }

    /** 结算购物车里已勾选的商品：与"购物车结算"按钮走同一批数据。 */
    public Draft prepareFromCart(Long userId, Long addressId, boolean useBestCoupon, boolean payNow) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        List<CartItem> selected = cartItemMapper.selectList(new LambdaQueryWrapper<CartItem>()
                .eq(CartItem::getUserId, userId).eq(CartItem::getSelected, 1));
        if (selected.isEmpty()) throw new BusinessException("购物车里没有已选商品，请先勾选要结算的商品");
        List<Item> items = selected.stream()
                .map(item -> new Item(item.getProductId(), item.getQuantity(), item.getId())).toList();
        return build(userId, items, addressId, useBestCoupon, payNow);
    }

    /** 组合下单：搭配清单里的多件商品一次成单，仍走同一套校验与一次性 token。 */
    public Draft prepareBundle(Long userId, List<Item> items, Long addressId, boolean useBestCoupon, boolean payNow) {
        return build(userId, items, addressId, useBestCoupon, payNow);
    }

    /**
     * 确认下单：token 一次性消费，随后按当前价格、库存、券、地址重建订单。
     * 金额与草稿不一致时直接拒绝，让用户重新确认，不做"按新价静默下单"。
     */
    public Result confirm(Long userId, String token, boolean payNow) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        if (token == null || token.isBlank()) throw new BusinessException("确认凭证无效");
        String key = key(userId, token);
        Draft draft = read(key);
        // 抢占删除：并发的第二次确认拿到 false，直接 409，避免重复下单
        if (!Boolean.TRUE.equals(redisTemplate.delete(key))) throw new BusinessException(409, "操作已被执行");
        try {
            checkStillValid(userId, draft);
        } catch (BusinessException exception) {
            // 价格或优惠变动属于"用户重新确认即可"的情况，草稿仍然有效，放回去而不是让用户从头再说一遍；
            // 地址失效、商品下架这类草稿已无意义，按过期处理
            if (exception.getCode() == 409) write(userId, draft);
            throw exception;
        }

        List<OrderCreateCommand.Item> items = draft.items().stream()
                .map(line -> new OrderCreateCommand.Item(line.productId(), line.quantity(), line.cartItemId())).toList();
        TradeOrder order = orderService.createFromItems(userId, draft.requestNo(), draft.addressId(),
                "AI 一键下单", draft.userCouponId(), items);

        boolean paid = false;
        String message = "订单已创建，请在 30 分钟内完成支付";
        // 是否支付只由本次确认请求决定：草稿里的 payNow 只是模型识别到的默认意图，用于前端高亮按钮，
        // 不能因为用户说了"一起付款"就让"仅下单"按钮也扣款
        if (payNow) {
            try {
                paymentService.mockPay(userId, order.getOrderNo());
                paid = true;
                message = "订单已创建并完成演示支付";
                // 支付在同一事务内改了状态，返回前回读一次，避免响应里 paid=true 却显示 UNPAID
                order = latest(userId, order);
            } catch (BusinessException exception) {
                message = "订单已创建，但支付未完成：" + exception.getMessage();
            }
        }
        recordBehavior(userId, draft, order, paid);
        return new Result(order, paid, message);
    }

    /** 确认前复核草稿：地址归属、当前价与快照一致、券仍可用且优惠额未变。 */
    private void checkStillValid(Long userId, Draft draft) {
        UserAddress address = addressMapper.selectById(draft.addressId());
        if (address == null || !userId.equals(address.getUserId())) {
            throw new BusinessException(403, "收货地址已失效，请重新发起下单");
        }
        BigDecimal total = BigDecimal.ZERO;
        for (Line line : draft.items()) {
            Product product = requireBuyable(line.productId(), line.quantity());
            total = total.add(product.getPrice().multiply(BigDecimal.valueOf(line.quantity())));
        }
        total = scale(total);
        if (total.compareTo(draft.originalAmount()) != 0) {
            throw new BusinessException(409, "商品价格已变动，请重新确认订单");
        }
        verifyCouponStillValid(draft, userId, total);
    }

    public void cancel(Long userId, String token) {
        if (userId == null || token == null) return;
        redisTemplate.delete(key(userId, token));
    }

    public AgentActionView toView(Draft draft) {
        List<AgentActionView.Line> lines = draft.items().stream()
                .map(line -> new AgentActionView.Line(line.productId(), line.productName(), line.quantity(),
                        line.price(), line.amount())).toList();
        Line first = draft.items().get(0);
        int quantity = draft.items().stream().mapToInt(Line::quantity).sum();
        AgentActionView.Checkout checkout = new AgentActionView.Checkout(lines, draft.addressId(),
                draft.receiver(), draft.phone(), draft.addressText(), draft.originalAmount(),
                draft.discountAmount(), draft.payableAmount(), draft.couponName(), draft.payNow(),
                payHint(draft.originalAmount(), draft.discountAmount(), draft.payableAmount()));
        return new AgentActionView(draft.token(), "PLACE_ORDER", first.productId(), first.productName(),
                quantity, draft.payableAmount(), summary(), checkout);
    }

    /** 给模型和前端共用的草稿摘要，金额只引用服务端计算结果。 */
    public String describe(Draft draft) {
        StringBuilder text = new StringBuilder("已生成下单草稿（未创建订单）：");
        for (Line line : draft.items()) {
            text.append("\n· ").append(line.productName()).append(" × ").append(line.quantity())
                    .append("，小计 ¥").append(line.amount());
        }
        text.append("\n收货人：").append(draft.receiver()).append("，电话：").append(maskPhone(draft.phone()))
                .append("，地址：").append(draft.addressText());
        text.append("\n商品合计 ¥").append(draft.originalAmount());
        if (draft.couponName() != null) text.append("，优惠券「").append(draft.couponName())
                .append("」减 ¥").append(draft.discountAmount());
        text.append("，应付 ¥").append(draft.payableAmount());
        text.append("\n").append(payHint(draft.originalAmount(), draft.discountAmount(), draft.payableAmount()));
        return text.toString();
    }

    // ---------------------------------------------------------------- 内部

    private Draft build(Long userId, List<Item> source, Long addressId, boolean useBestCoupon, boolean payNow) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        List<Item> items = normalize(source);
        List<Product> products = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Item item : items) {
            Product product = requireBuyable(item.productId(), item.quantity());
            products.add(product);
            total = total.add(product.getPrice().multiply(BigDecimal.valueOf(item.quantity())));
        }
        total = scale(total);
        if (products.stream().map(Product::getSellerId).filter(Objects::nonNull).distinct().count() > 1) {
            throw new BusinessException("暂不支持跨商家合并下单，请分别选择同一商家的商品");
        }

        UserAddress address = resolveAddress(userId, addressId);
        CouponPick coupon = useBestCoupon ? bestCoupon(userId, total) : CouponPick.NONE;
        BigDecimal payable = scale(total.subtract(coupon.discount()));
        if (payable.compareTo(MIN_PAYABLE) < 0) throw new BusinessException("订单金额过低，无法下单");

        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            Product product = products.get(i);
            lines.add(new Line(product.getId(), product.getName(), item.quantity(), scale(product.getPrice()),
                    scale(product.getPrice().multiply(BigDecimal.valueOf(item.quantity()))), item.cartItemId()));
        }
        Draft draft = new Draft(UUID.randomUUID().toString().replace("-", ""), userId, address.getId(),
                address.getReceiver(), address.getPhone(), addressText(address), lines, total,
                coupon.discount(), payable, coupon.userCouponId(), coupon.name(), payNow,
                UUID.randomUUID().toString().replace("-", ""));
        write(userId, draft);
        return draft;
    }

    /** 同一商品的多行合并数量（购物车已保证唯一，这里兜住模型重复传参）。 */
    private List<Item> normalize(List<Item> source) {
        if (source == null || source.isEmpty()) throw new BusinessException("请先选择要下单的商品");
        Map<Long, Item> merged = new LinkedHashMap<>();
        for (Item item : source) {
            if (item.productId() == null) throw new BusinessException("商品信息不完整，请重新选择商品");
            int quantity = item.quantity() == null ? 1 : item.quantity();
            if (quantity < 1 || quantity > MAX_QUANTITY) throw new BusinessException("单件商品数量需在 1~" + MAX_QUANTITY + " 之间");
            Item exists = merged.get(item.productId());
            if (exists == null) {
                merged.put(item.productId(), new Item(item.productId(), quantity, item.cartItemId()));
            } else {
                int sum = exists.quantity() + quantity;
                if (sum > MAX_QUANTITY) throw new BusinessException("单件商品数量需在 1~" + MAX_QUANTITY + " 之间");
                merged.put(item.productId(), new Item(item.productId(), sum, exists.cartItemId()));
            }
        }
        if (merged.size() > MAX_LINES) throw new BusinessException("一次最多结算 " + MAX_LINES + " 种商品，请分批下单");
        return new ArrayList<>(merged.values());
    }

    private Product requireBuyable(Long productId, Integer quantity) {
        Product product = productMapper.selectById(productId);
        if (product == null || product.getStatus() == null || product.getStatus() != 1) {
            throw new BusinessException(404, "商品不存在或已下架");
        }
        int stock = product.getStock() == null ? 0 : product.getStock();
        if (stock < quantity) {
            throw new BusinessException("「" + product.getName() + "」库存不足，当前仅剩 " + stock + " 件");
        }
        return product;
    }

    private UserAddress resolveAddress(Long userId, Long addressId) {
        UserAddress address = addressId == null ? defaultAddress(userId) : addressMapper.selectById(addressId);
        if (address == null) throw new BusinessException("还没有收货地址，请先在个人中心添加");
        if (!userId.equals(address.getUserId())) throw new BusinessException(403, "收货地址无效或不属于当前用户");
        return address;
    }

    private UserAddress defaultAddress(Long userId) {
        List<UserAddress> addresses = addressMapper.selectList(new LambdaQueryWrapper<UserAddress>()
                .eq(UserAddress::getUserId, userId)
                .orderByDesc(UserAddress::getIsDefault).orderByDesc(UserAddress::getId).last("LIMIT 1"));
        return addresses.isEmpty() ? null : addresses.get(0);
    }

    /** 自动挑优惠最大的可用券：与购物车结算的默认选中规则保持一致。 */
    private CouponPick bestCoupon(Long userId, BigDecimal total) {
        OrderPreview preview = couponService.preview(userId, total, null);
        if (preview.bestUserCouponId() == null) return CouponPick.NONE;
        Long best = preview.bestUserCouponId();
        return preview.coupons().stream()
                .filter(option -> option.usable() && best.equals(option.userCouponId()))
                .findFirst()
                .map(option -> new CouponPick(best, option.name(), scale(option.discountAmount())))
                .orElse(CouponPick.NONE);
    }

    private void verifyCouponStillValid(Draft draft, Long userId, BigDecimal total) {
        if (draft.userCouponId() == null) {
            if (draft.discountAmount().signum() != 0) throw new BusinessException(409, "订单优惠信息已变化，请重新确认");
            return;
        }
        OrderPreview preview = couponService.preview(userId, total, draft.userCouponId());
        OrderPreview.Option selected = preview.coupons().stream()
                .filter(option -> draft.userCouponId().equals(option.userCouponId()))
                .findFirst().orElse(null);
        if (selected == null || !selected.usable()) {
            throw new BusinessException(409, "优惠券已不可用，请重新确认订单");
        }
        if (scale(selected.discountAmount()).compareTo(scale(draft.discountAmount())) != 0) {
            throw new BusinessException(409, "优惠金额已变化，请重新确认订单");
        }
    }

    private void write(Long userId, Draft draft) {
        try {
            redisTemplate.opsForValue().set(key(userId, draft.token()), objectMapper.writeValueAsString(draft), TTL);
        } catch (DataAccessException | com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new BusinessException(503, "确认服务暂不可用，请稍后重试");
        }
    }

    private Draft read(String key) {
        String value;
        try {
            value = redisTemplate.opsForValue().get(key);
        } catch (DataAccessException exception) {
            throw new BusinessException(503, "确认服务暂不可用，请稍后重试");
        }
        if (value == null || value.isBlank()) throw new BusinessException(404, "操作已过期或已执行，请重新发起");
        try {
            return objectMapper.readValue(value, Draft.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            log.warn("下单草稿解析失败，按过期处理", exception);
            throw new BusinessException(404, "操作已过期或已执行，请重新发起");
        }
    }

    private String key(Long userId, String token) {
        return KEY_PREFIX + userId + ":" + token;
    }

    private String payHint(BigDecimal original, BigDecimal discount, BigDecimal payable) {
        return "确认后将创建订单：商品合计 ¥" + original + "，优惠 ¥" + discount + "，应付 ¥" + payable
                + "；" + (mockPayEnabled ? "可在订单页或用“一键下单并支付”完成演示支付。" : "当前演示支付已关闭，请到订单页完成支付。");
    }

    private String summary() {
        return "确认后才会创建订单，10 分钟内有效；金额与库存会在确认时重新校验，价格变动将提示重新确认。";
    }

    /** 支付后回读订单最新状态；回读失败不影响已完成的支付，返回创建时的快照。 */
    private TradeOrder latest(Long userId, TradeOrder order) {
        try {
            OrderView view = orderService.detail(userId, order.getId());
            if (view != null && view.order() != null) return view.order();
        } catch (RuntimeException exception) {
            log.warn("支付后回读订单失败 orderNo={}", order.getOrderNo(), exception);
        }
        return order;
    }

    private void recordBehavior(Long userId, Draft draft, TradeOrder order, boolean paid) {        try {
            behaviorService.record(userId, draft.items().get(0).productId(), "AI_ORDER",
                    "{\"orderNo\":\"" + order.getOrderNo() + "\",\"paid\":" + paid + "}");
        } catch (RuntimeException exception) {
            // 行为埋点失败不能影响已经落库的订单
            log.warn("AI 下单行为记录失败 orderNo={}", order.getOrderNo(), exception);
        }
    }

    private String addressText(UserAddress address) {
        return address.getProvince() + address.getCity() + address.getDistrict() + address.getDetail();
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) return phone == null ? "" : phone;
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private record CouponPick(Long userCouponId, String name, BigDecimal discount) {
        static final CouponPick NONE = new CouponPick(null, null, BigDecimal.ZERO);
    }
}
