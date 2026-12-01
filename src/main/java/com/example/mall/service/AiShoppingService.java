package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.AgentActionView;
import com.example.mall.vo.AgentStageView;
import com.example.mall.vo.AgentToolStep;
import com.example.mall.vo.AiChatResponse;
import com.example.mall.vo.KnowledgeCitation;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AiShoppingService {
    private static final Logger log = LoggerFactory.getLogger(AiShoppingService.class);
    private static final Pattern QUANTITY_PATTERN = Pattern.compile("(\\d{1,2})\\s*(?:件|个|台|只|份|条|瓶|盒)");
    private final AiAgentToolService toolService;
    private final AnswerFactGuard factGuard;
    private final AiConversationService conversationService;
    private final AiRateLimiter rateLimiter;
    private final UserBehaviorService behaviorService;
    private final ProductMapper productMapper;
    private final CartService cartService;
    private final OrderService orderService;
    private final ProductSpecService productSpecService;
    private final AgentActionService actionService;
    private final AgentCheckoutService checkoutService;
    private final KnowledgeService knowledgeService;
    private final ShoppingPipeline pipeline;
    private final ChatLanguageModel chatLanguageModel;
    private final String shoppingPrompt;
    private final String comparePrompt;
    private final String servicePrompt;
    private final boolean enabled;
    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final double temperature;
    private final long timeoutSeconds;

    public AiShoppingService(AiAgentToolService toolService, AnswerFactGuard factGuard,
                             AiConversationService conversationService, AiRateLimiter rateLimiter,
                             UserBehaviorService behaviorService, ProductMapper productMapper,
                             CartService cartService, OrderService orderService,
                             ProductSpecService productSpecService, AgentActionService actionService,
                             AgentCheckoutService checkoutService,
                             KnowledgeService knowledgeService, ShoppingPipeline pipeline,
                             @Value("classpath:prompts/shopping-agent.txt") Resource promptResource,
                             @Value("classpath:prompts/agent-compare.txt") Resource comparePromptResource,
                             @Value("classpath:prompts/agent-service.txt") Resource servicePromptResource,
                             @Value("${mall.ai.enabled:false}") boolean enabled,
                             @Value("${mall.ai.api-key:}") String apiKey,
                             @Value("${mall.ai.base-url:https://api.deepseek.com}") String baseUrl,
                             @Value("${mall.ai.model:deepseek-chat}") String model,
                             @Value("${mall.ai.temperature:0.3}") double temperature,
                             @Value("${mall.ai.timeout-seconds:20}") long timeoutSeconds) {
        this.toolService = toolService;
        this.factGuard = factGuard;
        this.conversationService = conversationService;
        this.rateLimiter = rateLimiter;
        this.behaviorService = behaviorService;
        this.productMapper = productMapper;
        this.cartService = cartService;
        this.orderService = orderService;
        this.productSpecService = productSpecService;
        this.actionService = actionService;
        this.checkoutService = checkoutService;
        this.knowledgeService = knowledgeService;
        this.pipeline = pipeline;
        this.shoppingPrompt = readPrompt(promptResource);
        this.comparePrompt = readPrompt(comparePromptResource);
        this.servicePrompt = readPrompt(servicePromptResource);
        this.enabled = enabled;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.model = model;
        this.temperature = temperature;
        this.timeoutSeconds = timeoutSeconds;
        this.chatLanguageModel = enabled && apiKey != null && !apiKey.isBlank()
                ? OpenAiChatModel.builder().baseUrl(baseUrl).apiKey(apiKey).modelName(model)
                .temperature(temperature).timeout(Duration.ofSeconds(timeoutSeconds)).maxRetries(1).build() : null;
    }

    /**
     * 对话入口：先按意图路由到多 Agent 链路，任何一步异常都退回单 Agent 兜底。
     *
     * <p>路由优先级：平台规则命中 → 规则问答；下单 → 带工具的模型 Agent（草稿仍要用户确认）；
     * 订单/售后 → 服务 Agent；其余 → 需求理解 → 检索 → 比较（→ 购物车与服务）。</p>
     */
    public AiChatResponse chat(Long userId, String conversationId, String message) {
        // 先确认会话归属再计入频率：越权请求不应该消耗自己的提问配额
        String sessionId = conversationService.begin(userId, conversationId);
        rateLimiter.acquire(userId);
        AiAgentToolService.ToolContext context = toolService.collect(userId, message);
        KnowledgeService.SearchResult knowledge = knowledgeService.search(message, 3);
        String intent = context.intent();
        // 知识库命中不必然优先：问句里有明确商品诉求时，命中往往只是"发货""退货"这类词撞上了条目，
        // 不能让规则答案盖掉导购（"推荐发货快的耳机"就是这种）。命中但无商品诉求才走规则优先。
        boolean ruleLed = knowledge.hit() && !IntentClassifier.wantsProduct(message);
        KnowledgeService.SearchResult effective = ruleLed
                ? knowledge : new KnowledgeService.SearchResult(List.of(), false);
        ShoppingPipeline.Outcome outcome;
        try {
            if (ruleLed) {
                outcome = modelOrFallback(userId, sessionId, message, context, effective);
            } else if ("CHECKOUT".equals(intent) && !wantsBundle(message)) {
                // 直接下单走带工具的模型 Agent，草稿必须由用户在前端确认；
                // 但"搭配一套再下单"需要先检索与搭配，交给完整链路
                outcome = modelOrFallback(userId, sessionId, message, context, effective);
            } else if ("ORDER_SERVICE".equals(intent) || "AFTER_SALE".equals(intent)) {
                outcome = pipeline.service(message, intent, context.facts(), effective,
                        chatLanguageModel, servicePrompt);
            } else {
                outcome = pipeline.shopping(userId, message, intent, effective,
                        chatLanguageModel, comparePrompt);
            }
        } catch (RuntimeException exception) {
            log.warn("多 Agent 链路异常，退回单 Agent 兜底: {}", exception.getMessage());
            Fallback fallback = fallback(userId, message, context, effective);
            outcome = new ShoppingPipeline.Outcome(fallback.reply(), intent,
                    context.products().stream().map(Product::getId).toList(),
                    pipeline.serviceOnlyStages("链路异常，已退回单 Agent", "FALLBACK"),
                    fallback.action(), true, List.of(), false, List.of(), knowledge.citations());
        }
        behaviorService.record(userId, context.products().isEmpty() ? null : context.products().get(0).getId(),
                "AI_QUERY", "{\"intent\":\"" + intent + "\"}");
        conversationService.append(userId, sessionId, message, outcome.reply());
        return new AiChatResponse(sessionId, outcome.reply(), outcome.intent(), outcome.productIds(),
                outcome.factTrusted(), outcome.factIssues(), outcome.modelRejected(),
                // 判断类措辞不阻断回答，但要让调用方看得见"这句是主观判断，不是参数结论"
                factGuard.unverified(outcome.reply()),
                outcome.toolTrace(), outcome.action(), outcome.citations(), outcome.stages());
    }

    /** 搭配类请求需要先检索再成单，不能直接落到单商品下单工具。 */
    private boolean wantsBundle(String message) {
        return containsAny(message, "搭配", "套装", "配齐", "一起买", "全套", "清单", "组合", "凑单");
    }

    /**
     * 带工具的模型 Agent 与降级兜底：用于平台规则问答与下单。
     * 工具轨迹、事实校验、待确认草稿都沿用它，保证写操作闸门不因多 Agent 改造而变化。
     */
    private ShoppingPipeline.Outcome modelOrFallback(Long userId, String sessionId, String message,
                                                     AiAgentToolService.ToolContext context,
                                                     KnowledgeService.SearchResult knowledge) {
        String knowledgeSection = knowledgeSection(knowledge);
        String reply;
        boolean factTrusted = true;
        List<String> factIssues = List.of();
        List<AgentToolStep> toolTrace = List.of();
        AgentActionView pending = null;
        String source = "RULE";
        boolean rejected = false;
        if (chatLanguageModel != null) {
            LangChainShoppingTools tools = new LangChainShoppingTools(userId, productMapper, cartService,
                    orderService, productSpecService, actionService, checkoutService);
            try {
                reply = callRemote(userId, sessionId, message, context, tools, knowledgeSection);
                toolTrace = tools.steps();
                // 资料正文里的天数、金额同样是合法事实，不并入白名单会把正确回答判成幻觉
                factIssues = factGuard.check(reply,
                        context.facts() + "\n" + knowledgeService.render(knowledge.citations()), message);
                if (factIssues.isEmpty()) {
                    pending = tools.pendingAction();
                    source = "MODEL";
                } else {
                    log.warn("AI 回答未通过事实校验，已降级为事实渲染：{}", factIssues);
                    Fallback fallback = fallback(userId, message, context, knowledge);
                    reply = fallback.reply();
                    pending = fallback.action();
                    factTrusted = false;
                    rejected = true;
                }
            } catch (Exception exception) {
                Fallback fallback = fallback(userId, message, context, knowledge);
                reply = fallback.reply();
                pending = fallback.action();
            }
        } else {
            Fallback fallback = fallback(userId, message, context, knowledge);
            reply = fallback.reply();
            pending = fallback.action();
        }
        String summary = "CHECKOUT".equals(context.intent())
                ? (pending != null ? "已生成下单草稿，等待用户确认" : "下单咨询，未生成草稿")
                : "平台规则问答";
        List<AgentStageView> stages = pipeline.serviceOnlyStages(summary, source);
        return new ShoppingPipeline.Outcome(reply, context.intent(),
                context.products().stream().map(Product::getId).toList(), stages, pending,
                factTrusted, factIssues, rejected, toolTrace, knowledge.citations());
    }

    public List<Product> recommendations(Long userId) {
        return toolService.collect(userId, "根据我的偏好做个性化推荐").products();
    }

    private String callRemote(Long userId, String conversationId, String message,
                              AiAgentToolService.ToolContext context, LangChainShoppingTools tools,
                              String knowledgeSection) throws Exception {
        if (chatLanguageModel == null) throw new IllegalStateException("AI model is disabled");
        String history = conversationService.history(userId, conversationId).stream()
                .map(item -> item.role() + ": " + item.content()).reduce((left, right) -> left + "\n" + right).orElse("");
        String userPrompt = history.isBlank() ? message : "对话历史（仅供参考）：\n" + history + "\n当前用户请求：\n" + message;
        ShoppingAgent agent = AiServices.builder(ShoppingAgent.class)
                .chatLanguageModel(chatLanguageModel)
                .systemMessageProvider(ignored -> systemPrompt(context, knowledgeSection))
                .tools(tools)
                .build();
        return agent.chat(userPrompt);
    }

    /** 提示词在启动时读入，避免每次对话都读一次 classpath 资源。 */
    private String systemPrompt(AiAgentToolService.ToolContext context, String knowledgeSection) {
        if (shoppingPrompt == null) throw new IllegalStateException("AI prompt unavailable");
        return shoppingPrompt.replace("{{INTENT}}", context.intent())
                .replace("{{TOOL_FACTS}}", context.facts())
                .replace("{{KNOWLEDGE_SECTION}}", knowledgeSection);
    }

    /**
     * 三段式：命中给资料并要求标注引用；判定为规则问题但没命中，要求模型明说“未查到”；商品导购则完全不注入。
     * 第三段是防回归的关键——不能因为接了知识库就把导购带偏。
     */
    private String knowledgeSection(KnowledgeService.SearchResult knowledge) {
        if (knowledge.hit()) {
            return "【平台规则资料】只能依据以下资料回答，并在句末用 [1][2] 标注引用编号；资料没覆盖的部分直接说明“平台暂未公布该规则”。\n"
                    + knowledgeService.render(knowledge.citations());
        }
        if (knowledge.attempted()) {
            return "【平台规则资料】用户问的是平台规则，但资料库中没有匹配条目。请明确说明“平台暂未公布该规则”，"
                    + "建议联系客服或查看对应页面，禁止用常识补全。";
        }
        return "";
    }

    private String localReply(AiAgentToolService.ToolContext context, KnowledgeService.SearchResult knowledge) {        String rule = knowledgeService.render(knowledge.citations());
        boolean hasRecord = hasRecord(context.facts());
        // 命中规则时规则优先：问“券能不能叠加”被识别成导购意图时，商品列表不能盖掉答案
        if (!hasRecord && knowledge.hit()) {
            StringBuilder reply = new StringBuilder("根据平台规则：\n").append(rule);
            if (!context.products().isEmpty()) {
                reply.append("\n\n如需选购相关商品，告诉我预算和品类，我可以继续推荐。");
            }
            return reply.append("\n以上为知识库原文，具体以页面实际显示为准。").toString();
        }
        // 判定为规则问题却没检索到，必须明说未查到，不能拿商品推荐敷衍
        if (!hasRecord && knowledge.attempted()) {
            return "平台暂未公布该规则，建议联系客服或查看对应页面确认；涉及具体订单的问题可以在「我的订单」查看实时状态。";
        }
        if ("ORDER_SERVICE".equals(context.intent())) {
            return "我已为你查询最近订单：\n" + context.facts() + "\n你也可以在“我的订单”中执行支付、取消或确认收货。";
        }
        if ("AFTER_SALE".equals(context.intent())) {
            String base = "我已查看你的售后信息：\n" + context.facts() + "\n如需申请，请提供对应订单、售后类型和原因；退款进度以审核状态为准。";
            return rule.isBlank() ? base : base + "\n\n平台规则：\n" + rule;
        }
        if (context.products().isEmpty()) {
            return rule.isBlank() ? "暂时没有找到符合条件且有库存的商品。可以放宽预算，或告诉我品类、使用场景和偏好。" : rule;
        }
        // 对比意图优先用结构化参数渲染：模型不可用时也能给出可核对的结论
        if ("PRODUCT_COMPARE".equals(context.intent()) && context.products().size() >= 2) {
            String ids = context.products().stream().map(product -> String.valueOf(product.getId()))
                    .reduce((left, right) -> left + "," + right).orElse("");
            try {
                return "我按结构化参数为你做了对比：\n" + productSpecService.describe(ids)
                        + "\n价格与库存为实时数据；参数来自商品维护的结构化字段，未维护的项显示为暂无数据。";
            } catch (com.example.mall.common.BusinessException ignored) {
                // 参数缺失不阻断兜底回复，继续走下面的通用文案
            }
        }
        String title = "PRODUCT_COMPARE".equals(context.intent()) ? "我按价格、库存和热度为你做了对比：" : "结合你的需求和站内行为，我推荐：";
        StringBuilder reply = new StringBuilder(title);
        for (Product product : context.products()) {
            BigDecimal price = product.getPrice() == null ? BigDecimal.ZERO : product.getPrice();
            reply.append("\n· ").append(product.getName()).append("（¥").append(price).append("）：")
                    .append(product.getDescription() == null || product.getDescription().isBlank() ? "当前有货" : product.getDescription())
                    .append("，库存 ").append(product.getStock()).append(" 件");
        }
        reply.append("\n推荐只基于当前在售商品与站内数据；告诉我预算和使用场景，我可以继续缩小范围。");
        return reply.toString();
    }

    /** 提示词读取失败不应让服务启动失败：对应 Agent 会自动退回模板。 */
    private static String readPrompt(Resource resource) {
        if (resource == null) return null;
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (java.io.IOException exception) {
            log.warn("Agent 提示词读取失败，将使用模板降级: {}", exception.getMessage());
            return null;
        }
    }

    /** 事实里出现具体单号才说明用户在问自己的单据，此时状态优先于规则。 */
    private boolean hasRecord(String facts) {
        return facts != null && facts.matches("(?s).*(AS\\d{6,}|\\d{14}).*");
    }

    // ---------------------------------------------------------------- 下单兜底

    private record Fallback(String reply, AgentActionView action) { }

    private record LocalCheckout(String reply, AgentActionView action) { }

    /**
     * 模型不可用、调用异常或回答未通过事实校验时的统一出口。
     *
     * <p>下单是唯一需要在降级路径里保留的写能力：它不依赖模型生成文案，只需要把"结算购物车"
     * 或"能唯一命中的商品"翻译成草稿，仍然要用户点确认才落库。其余意图继续走只读的事实地毯。</p>
     */
    private Fallback fallback(Long userId, String message, AiAgentToolService.ToolContext context,
                              KnowledgeService.SearchResult knowledge) {
        if ("CHECKOUT".equals(context.intent())) {
            LocalCheckout checkout = localCheckout(userId, message, context);
            return new Fallback(checkout.reply(), checkout.action());
        }
        return new Fallback(localReply(context, knowledge), null);
    }

    /** 确定性下单：只认购物车结算和能唯一命中的商品，拿不准就让用户补充，不猜商品也不猜数量。 */
    private LocalCheckout localCheckout(Long userId, String message, AiAgentToolService.ToolContext context) {
        boolean payNow = containsAny(message, "支付", "付款", "付钱", "付了", "买下");
        try {
            AgentCheckoutService.Draft draft;
            if (containsAny(message, "购物车", "都买", "全买", "一起结算", "一起买")) {
                draft = checkoutService.prepareFromCart(userId, null, true, payNow);
            } else {
                Product target = singleTarget(message, context);
                draft = checkoutService.prepare(userId, target.getId(), extractQuantity(message), null, true, payNow);
            }
            return new LocalCheckout(checkoutService.describe(draft) + "\n确认后才会真正创建订单。",
                    checkoutService.toView(draft));
        } catch (BusinessException exception) {
            return new LocalCheckout("暂时无法生成订单：" + exception.getMessage()
                    + "\n你可以先确认收货地址、购物车勾选和库存，再告诉我要下单的商品。", null);
        }
    }

    /** 从当前事实的商品候选里定位唯一目标；多件相似商品时必须让用户说清楚。 */
    private Product singleTarget(String message, AiAgentToolService.ToolContext context) {
        List<Product> products = context.products();
        if (products.isEmpty()) throw new BusinessException("没有找到要下单的在售商品，请告诉我要买的商品名称");
        List<Product> byName = products.stream().filter(product -> message.contains(product.getName())).toList();
        if (byName.size() == 1) return byName.get(0);
        List<String> words = AiAgentToolService.CATEGORY_WORDS.stream().filter(message::contains).toList();
        List<Product> byWord = products.stream()
                .filter(product -> words.stream().anyMatch(word -> product.getName().contains(word)))
                .toList();
        if (byWord.size() == 1) return byWord.get(0);
        if (products.size() == 1) return products.get(0);
        throw new BusinessException("有多个候选商品，请告诉我要下单哪一件，或说“结算购物车”");
    }

    private int extractQuantity(String message) {
        Matcher matcher = QUANTITY_PATTERN.matcher(message);
        if (!matcher.find()) return 1;
        int quantity = Integer.parseInt(matcher.group(1));
        return Math.max(1, Math.min(quantity, 50));
    }

    private boolean containsAny(String text, String... words) {
        if (text == null) return false;
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }
}
