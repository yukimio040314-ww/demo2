package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.AfterSale;
import com.example.mall.entity.CartItem;
import com.example.mall.entity.OrderItem;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.UserAddress;
import com.example.mall.mapper.AfterSaleMapper;
import com.example.mall.mapper.CartItemMapper;
import com.example.mall.mapper.OrderItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.mapper.UserAddressMapper;
import com.example.mall.vo.OrderPreview;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AiAgentToolService {
    public record ToolContext(String intent, String facts, List<Product> products) { }

    /**
     * 预算必须带单位或明确的前缀/区间词。裸数字不能当预算：下单场景里“2 件”“3 个”会被误判成 2 元预算，
     * 把候选商品全部过滤掉，最终表现成“没有找到要下单的商品”。
     */
    private static final Pattern BUDGET_PATTERN = Pattern.compile(
            "(\\d{1,7})\\s*(?:元|块)"
                    + "|(?:预算|不超过|低于|小于)\\s*(\\d{1,7})"
                    + "|(\\d{1,7})\\s*(?:以内|以下|左右)");
    /** "帮我选两款 / 挑 2 个" 这类带数量词的取舍请求，本质是对比，不能落到普通导购。 */
    private static final Pattern PICK_COUNT_PATTERN = Pattern.compile("选\\s*[两二三四2-4]\\s*[款项]");
    /**
     * 品类与强属性词表。检索和"从候选里定位下单商品"必须用同一份，否则会出现
     * 检索召回得到、下单却定位不到的口径漂移。
     */
    static final List<String> CATEGORY_WORDS = List.of("耳机", "降噪", "续航", "灯", "咖啡", "针织", "衣", "背包", "包", "手写板");
    private final ProductMapper productMapper;
    private final TradeOrderMapper orderMapper;
    private final OrderItemMapper itemMapper;
    private final AfterSaleMapper afterSaleMapper;
    private final FootprintService footprintService;
    private final CartItemMapper cartItemMapper;
    private final UserAddressMapper addressMapper;
    private final CouponService couponService;

    public AiAgentToolService(ProductMapper productMapper, TradeOrderMapper orderMapper, OrderItemMapper itemMapper,
                              AfterSaleMapper afterSaleMapper, FootprintService footprintService,
                              CartItemMapper cartItemMapper, UserAddressMapper addressMapper,
                              CouponService couponService) {
        this.productMapper = productMapper;
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.afterSaleMapper = afterSaleMapper;
        this.footprintService = footprintService;
        this.cartItemMapper = cartItemMapper;
        this.addressMapper = addressMapper;
        this.couponService = couponService;
    }

    public ToolContext collect(Long userId, String message) {
        String intent = detectIntent(message);
        return switch (intent) {
            case "ORDER_SERVICE" -> new ToolContext(intent, orderFacts(userId), List.of());
            case "AFTER_SALE" -> new ToolContext(intent, afterSaleFacts(userId), List.of());
            case "CHECKOUT" -> checkoutContext(userId, message);
            case "PRODUCT_COMPARE" -> productContext(intent, message, true, userId);
            case "PERSONAL_RECOMMENDATION" -> productContext(intent, message, false, userId);
            default -> productContext("SHOPPING_GUIDE", message, false, userId);
        };
    }

    private ToolContext productContext(String intent, String message, boolean compare, Long userId) {
        BigDecimal budget = extractBudget(message);
        List<String> terms = extractTerms(message);
        LambdaQueryWrapper<Product> query = new LambdaQueryWrapper<Product>()
                .eq(Product::getStatus, 1)
                .gt(Product::getStock, 0)
                .le(budget != null, Product::getPrice, budget)
                .orderByDesc(Product::getSales)
                .last("LIMIT 8");
        // 关键词必须下推到 SQL：先取全局热销再在内存里过滤，会把同类的低销量商品挤掉
        // （实测"对比降噪耳机"只能召回 2 款，头戴款因销量低不在前 5 名而被丢弃）
        if (!terms.isEmpty()) {
            query.and(outer -> {
                for (int index = 0; index < terms.size(); index++) {
                    if (index > 0) outer.or();
                    String term = terms.get(index);
                    outer.like(Product::getName, term).or()
                            .like(Product::getBrand, term).or()
                            .like(Product::getDescription, term);
                }
            });
        }
        List<Product> candidates = productMapper.selectList(query);

        if ("PERSONAL_RECOMMENDATION".equals(intent)) {
            // 偏好来自足迹投影：用户关闭个性化或清空足迹后列表为空，排序自然退回销量热门榜
            Set<Long> preferredIds = new LinkedHashSet<>(footprintService.preferredIds(userId, 20));
            List<Product> preferred = candidates.stream().filter(product -> preferredIds.contains(product.getId())).toList();
            if (!preferred.isEmpty()) {
                List<Product> reordered = new ArrayList<>(preferred);
                candidates.stream().filter(product -> !preferredIds.contains(product.getId())).forEach(reordered::add);
                candidates = reordered;
            }
        }
        candidates = candidates.stream().limit(compare ? 3 : 5).toList();
        String facts = candidates.isEmpty() ? "没有符合条件的在售商品。" : candidates.stream().map(this::productFact).reduce((left, right) -> left + "\n" + right).orElse("");
        return new ToolContext(intent, facts, candidates);
    }

    private String orderFacts(Long userId) {
        List<TradeOrder> orders = orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getUserId, userId).orderByDesc(TradeOrder::getId).last("LIMIT 5"));
        if (orders.isEmpty()) return "当前用户暂无订单。";
        return orders.stream().map(order -> "订单" + order.getOrderNo() + "：状态=" + order.getStatus() + "，金额=¥" + order.getTotalAmount()).reduce((left, right) -> left + "\n" + right).orElse("");
    }

    private String afterSaleFacts(Long userId) {
        List<AfterSale> records = afterSaleMapper.selectList(new LambdaQueryWrapper<AfterSale>().eq(AfterSale::getUserId, userId).orderByDesc(AfterSale::getId).last("LIMIT 5"));
        if (records.isEmpty()) return orderFacts(userId) + "\n当前用户暂无售后申请；可在已支付、已发货或已完成订单上申请售后。";
        return records.stream().map(item -> "售后单" + item.getAfterSaleNo() + "：类型=" + item.getType() + "，状态=" + item.getStatus() + "，原因=" + item.getReason()).reduce((left, right) -> left + "\n" + right).orElse("");
    }

    /**
     * 下单意图的事实包：地址、购物车、可用券和候选商品。模型据此复述"寄给谁、买什么、减多少、付多少"，
     * 但它只能引用这些事实里的数字，金额与地址最终仍由服务端在生成草稿时计算。
     */
    private ToolContext checkoutContext(Long userId, String message) {
        // "结算购物车"不该再注入全站热销候选，否则模型可能挑一个热销商品去下单
        boolean cartOnly = containsAny(message, "购物车", "都买", "全买", "一起结算");
        ToolContext base = cartOnly
                ? new ToolContext("CHECKOUT", "", List.of())
                : productContext("CHECKOUT", message, false, userId);
        StringBuilder facts = new StringBuilder(addressFacts(userId));
        BigDecimal cartAmount = cartFacts(userId, facts);
        facts.append(couponFacts(userId, cartAmount));
        if (!cartOnly) facts.append("【候选商品】\n").append(base.facts());
        return new ToolContext("CHECKOUT", facts.toString(), base.products());
    }

    private String addressFacts(Long userId) {
        List<UserAddress> addresses = addressMapper.selectList(new LambdaQueryWrapper<UserAddress>()
                .eq(UserAddress::getUserId, userId)
                .orderByDesc(UserAddress::getIsDefault).orderByDesc(UserAddress::getId).last("LIMIT 3"));
        if (addresses.isEmpty()) {
            return "【收货地址】当前用户还没有收货地址，无法生成订单，需要先到个人中心添加。\n";
        }
        StringBuilder text = new StringBuilder("【收货地址】默认地址ID=").append(addresses.get(0).getId()).append("\n");
        for (UserAddress address : addresses) {
            text.append("地址ID=").append(address.getId())
                    .append("，收货人=").append(address.getReceiver())
                    .append("，电话=").append(maskPhone(address.getPhone()))
                    .append("，地址=").append(address.getProvince()).append(address.getCity())
                    .append(address.getDistrict()).append(address.getDetail())
                    .append("，默认=").append(address.getIsDefault() != null && address.getIsDefault() == 1 ? "是" : "否")
                    .append("\n");
        }
        return text.toString();
    }

    private BigDecimal cartFacts(Long userId, StringBuilder facts) {
        List<CartItem> items = cartItemMapper.selectList(new LambdaQueryWrapper<CartItem>()
                .eq(CartItem::getUserId, userId).orderByDesc(CartItem::getId).last("LIMIT 10"));
        if (items.isEmpty()) {
            facts.append("【购物车】购物车为空。\n");
            return BigDecimal.ZERO;
        }
        Map<Long, Product> products = productMapper.selectBatchIds(
                        items.stream().map(CartItem::getProductId).distinct().toList()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        BigDecimal amount = BigDecimal.ZERO;
        facts.append("【购物车】\n");
        for (CartItem item : items) {
            Product product = products.get(item.getProductId());
            String name = product == null ? "商品已失效" : product.getName();
            BigDecimal price = product == null || product.getPrice() == null ? BigDecimal.ZERO : product.getPrice();
            amount = amount.add(price.multiply(BigDecimal.valueOf(item.getQuantity())));
            facts.append("购物车项ID=").append(item.getId()).append("，商品ID=").append(item.getProductId())
                    .append("，名称=").append(name).append("，数量=").append(item.getQuantity())
                    .append("，单价=¥").append(price).append("，已勾选=")
                    .append(item.getSelected() != null && item.getSelected() == 1 ? "是" : "否").append("\n");
        }
        facts.append("购物车已勾选合计金额=¥").append(amount.setScale(2, java.math.RoundingMode.HALF_UP)).append("\n");
        return amount;
    }

    private String couponFacts(Long userId, BigDecimal amount) {
        if (amount.signum() <= 0) return "【可用优惠】购物车为空，暂不计算优惠券。\n";
        try {
            OrderPreview preview = couponService.preview(userId, amount, null);
            List<OrderPreview.Option> usable = preview.coupons().stream().filter(OrderPreview.Option::usable).toList();
            if (usable.isEmpty()) return "【可用优惠】按购物车金额没有可用优惠券。\n";
            StringBuilder text = new StringBuilder("【可用优惠】\n");
            usable.stream().limit(3).forEach(option -> text.append("userCouponId=").append(option.userCouponId())
                    .append("，名称=").append(option.name())
                    .append("，门槛=¥").append(option.thresholdAmount())
                    .append("，可减=¥").append(option.discountAmount()).append("\n"));
            text.append("结算默认自动使用优惠最大的一张").append(preview.bestUserCouponId() == null ? ""
                    : "（userCouponId=" + preview.bestUserCouponId() + "）").append("。\n");
            return text.toString();
        } catch (RuntimeException exception) {
            return "【可用优惠】优惠券暂不可查询，下单时由服务端重新计算。\n";
        }
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) return phone == null ? "" : phone;
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private String detectIntent(String message) {
        String text = message.toLowerCase(Locale.ROOT);
        if (containsAny(text, "退款", "退货", "售后", "换货")) return "AFTER_SALE";
        // 下单是唯一带写能力的意图，先于"订单查询"判定；但"怎么下单""下单规则"这类流程咨询不能当成下单指令
        if (!containsAny(text, "规则", "怎么", "如何", "能不能", "可以吗", "支持", "流程")
                && containsAny(text, "下单", "结算", "结账", "直接买", "帮我买", "拍下", "一键买")) {
            return "CHECKOUT";
        }
        if (containsAny(text, "订单", "物流", "发货", "到哪", "收货")) return "ORDER_SERVICE";
        if (containsAny(text, "比较", "对比", "区别", "哪个好", "怎么选", "选哪", "取舍", "二选一")) return "PRODUCT_COMPARE";
        if (PICK_COUNT_PATTERN.matcher(text).find()) return "PRODUCT_COMPARE";
        if (containsAny(text, "适合我", "猜你喜欢", "个性化", "根据我的")) return "PERSONAL_RECOMMENDATION";
        return "SHOPPING_GUIDE";
    }

    private BigDecimal extractBudget(String message) {
        Matcher matcher = BUDGET_PATTERN.matcher(message);
        // 三个分支只有一个会命中，取第一个非空分组即用户最先说出的预算
        while (matcher.find()) {
            for (int group = 1; group <= matcher.groupCount(); group++) {
                if (matcher.group(group) != null) return new BigDecimal(matcher.group(group));
            }
        }
        return null;
    }

    private List<String> extractTerms(String message) {
        // "通勤""数码""家居"这类场景/类目词几乎出现在所有商品描述里，作为关键词没有区分度，
        // 会把背包、咖啡机、外套一起召回；只保留真正的品类词。
        // 除品类名外，也收"降噪""续航"这类强指向的属性词：用户常只说需求不说品类
        return CATEGORY_WORDS.stream().filter(message::contains).toList();
    }

    private boolean containsAny(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private String productFact(Product product) {
        return "商品ID=" + product.getId() + "，名称=" + product.getName() + "，品牌=" + product.getBrand() + "，价格=¥" + product.getPrice() + "，库存=" + product.getStock() + "，销量=" + product.getSales() + "，描述=" + product.getDescription();
    }
}
