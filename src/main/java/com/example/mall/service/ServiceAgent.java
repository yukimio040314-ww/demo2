package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.AgentActionView;
import dev.langchain4j.model.chat.ChatLanguageModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 购物车与服务 Agent：把"选好了"落成可执行的下一步。
 *
 * <p>三个出口共用同一套事实：生成搭配清单、生成加购/下单草稿、回答订单与售后问题。
 * 草稿仍然是草稿——这一层不直接改购物车或创建订单，写操作统一交给前端的确认卡片。</p>
 */
@Service
public class ServiceAgent {
    private static final Logger log = LoggerFactory.getLogger(ServiceAgent.class);
    private static final BigDecimal MAX_BUNDLE_RATIO = new BigDecimal("2.0");
    private static final int COMPANION_SCAN = 12;
    private static final int COMPANION_LIMIT = 2;

    private final ProductMapper productMapper;
    private final AgentActionService actionService;
    private final AgentCheckoutService checkoutService;
    private final KnowledgeService knowledgeService;

    public ServiceAgent(ProductMapper productMapper, AgentActionService actionService,
                        AgentCheckoutService checkoutService, KnowledgeService knowledgeService) {
        this.productMapper = productMapper;
        this.actionService = actionService;
        this.checkoutService = checkoutService;
        this.knowledgeService = knowledgeService;
    }

    public record BundleItem(Long productId, String name, BigDecimal price, String reason) { }

    /**
     * @param total  清单合计（主件 + 搭配件）
     * @param reason 为什么这样配，可直接展示
     */
    public record Bundle(List<BundleItem> items, BigDecimal total, String reason) {
        public boolean hasCompanion() { return items.size() > 1; }
        public BundleItem main() { return items.get(0); }
    }

    public record DraftResult(AgentActionView action, String type, String summary) { }

    /** @param modelRejected 模型给了答案但未通过事实校验，已改用模板 */
    public record Answer(String reply, boolean modelUsed, boolean modelRejected) { }

    /**
     * 搭配清单：主件 + 最多 2 件互补商品。优先同商家（少一次运费、少一个包裹），
     * 预算有剩余时只选不超预算的搭配件，没有预算时用主件价格的 2 倍封顶，避免配出天价组合。
     */
    public Bundle bundle(RequirementAgent.Requirement requirement, SearchAgent.Candidate best) {
        BigDecimal mainPrice = best.price();
        BigDecimal cap = requirement.budgetMax() == null
                ? mainPrice.multiply(MAX_BUNDLE_RATIO)
                : requirement.budgetMax().subtract(mainPrice);
        if (cap.signum() <= 0) cap = mainPrice.multiply(new BigDecimal("0.5"));

        List<Product> companions = productMapper.selectList(new LambdaQueryWrapper<Product>()
                .select(Product::getId, Product::getSellerId, Product::getCategoryId, Product::getName,
                        Product::getPrice, Product::getStock, Product::getSales)
                .eq(Product::getStatus, 1)
                .gt(Product::getStock, 0)
                .ne(Product::getId, best.id())
                .ne(best.product().getCategoryId() != null, Product::getCategoryId,
                        best.product().getCategoryId())
                .le(Product::getPrice, cap)
                .orderByDesc(Product::getSales)
                .last("LIMIT " + COMPANION_SCAN));

        companions.sort(Comparator
                .comparing((Product product) -> !Objects.equals(product.getSellerId(), best.product().getSellerId()))
                .thenComparing(product -> product.getPrice() == null ? BigDecimal.ZERO : product.getPrice(),
                        Comparator.reverseOrder()));

        List<BundleItem> items = new ArrayList<>();
        items.add(new BundleItem(best.id(), best.name(), mainPrice, "主件：" + best.reason()));
        BigDecimal total = mainPrice;
        for (Product product : companions) {
            if (items.size() > COMPANION_LIMIT) break;
            BigDecimal price = product.getPrice() == null ? BigDecimal.ZERO : product.getPrice();
            if (total.add(price).compareTo(requirement.budgetMax() == null
                    ? mainPrice.multiply(MAX_BUNDLE_RATIO) : requirement.budgetMax()) > 0) {
                break;
            }
            boolean sameSeller = Objects.equals(product.getSellerId(), best.product().getSellerId());
            items.add(new BundleItem(product.getId(), product.getName(), price,
                    sameSeller ? "同商家，可合并发货" : "其他商家，需单独发货"));
            total = total.add(price);
        }
        String reason = items.size() == 1
                ? "同类里暂时没有更合适的搭配件，建议先只看主件。"
                : "主件 + " + (items.size() - 1) + " 件不同类目的搭配件"
                + (requirement.budgetMax() == null ? "" : "，没有超过预算 ¥" + money(requirement.budgetMax()));
        return new Bundle(List.copyOf(items), total, reason);
    }

    /**
     * 生成草稿：用户说"下单"就走订单草稿（多件一起成单），只说"加购"就只给主件加购草稿。
     * 加购草稿一次只支持一件，所以搭配件需要在文案里提示用户逐个确认。
     */
    public DraftResult draft(Long userId, RequirementAgent.Requirement requirement, Bundle bundle) {
        if (requirement.wantOrder()) {
            List<AgentCheckoutService.Item> items = bundle.items().stream()
                    .map(item -> new AgentCheckoutService.Item(item.productId(), 1, null)).toList();
            AgentCheckoutService.Draft draft = checkoutService.prepareBundle(userId, items, null, true,
                    requirement.payNow());
            return new DraftResult(checkoutService.toView(draft), "ORDER", checkoutService.describe(draft));
        }
        if (requirement.wantCart()) {
            int quantity = requirement.quantity() == null ? 1 : requirement.quantity();
            AgentActionService.Draft draft = actionService.prepare(userId, bundle.main().productId(), quantity);
            return new DraftResult(actionService.toView(draft), "CART",
                    "已生成加购草稿：" + draft.productName() + " × " + draft.quantity()
                            + "，确认后写入购物车。搭配件可以逐个让我加购。");
        }
        return null;
    }

    /**
     * 订单/售后问答：facts 由编排层用 {@link AiAgentToolService} 采集后传入，避免同一轮重复查库。
     * 模型可用时按事实生成，失败退回模板，模板同样只引用真实状态。
     */
    public Answer answer(String message, String intent, String facts, KnowledgeService.SearchResult knowledge,
                         ChatLanguageModel model, String promptTemplate, AnswerFactGuard guard) {
        String rule = knowledgeService.render(knowledge.citations());
        boolean rejected = false;
        if (model != null && promptTemplate != null && !promptTemplate.isBlank()) {
            try {
                String prompt = promptTemplate.replace("{{INTENT}}", intent)
                        .replace("{{FACTS}}", facts)
                        .replace("{{KNOWLEDGE}}", rule.isBlank() ? "无" : rule);
                String generated = model.generate(prompt);
                if (generated != null && !generated.isBlank()
                        && guard.check(generated, facts + "\n" + rule, message).isEmpty()) {
                    return new Answer(generated.trim(), true, false);
                }
                log.warn("服务 Agent 输出未通过事实校验，改用模板: {}", generated);
                rejected = true;
            } catch (Exception exception) {
                log.warn("服务 Agent 模型调用失败，改用模板: {}", exception.getMessage());
            }
        }
        return new Answer(template(intent, facts, rule), false, rejected);
    }

    private String template(String intent, String facts, String rule) {
        if ("AFTER_SALE".equals(intent)) {
            String base = "我已查看你的售后信息：\n" + facts
                    + "\n如需申请，请提供对应订单、售后类型和原因；退款进度以审核状态为准。";
            return rule.isBlank() ? base : base + "\n\n平台规则：\n" + rule;
        }
        String base = "我已为你查询最近订单：\n" + facts
                + "\n你也可以在「我的订单」中执行支付、取消或确认收货。";
        return rule.isBlank() ? base : base + "\n\n平台规则：\n" + rule;
    }

    private String money(BigDecimal value) {
        return value == null ? "0" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
