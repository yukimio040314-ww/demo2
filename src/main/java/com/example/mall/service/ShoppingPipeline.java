package com.example.mall.service;

import com.example.mall.vo.AgentActionView;
import com.example.mall.vo.AgentStageView;
import com.example.mall.vo.AgentToolStep;
import com.example.mall.vo.KnowledgeCitation;
import dev.langchain4j.model.chat.ChatLanguageModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 多 Agent 协作编排器：需求理解 → 商品检索 → 比较决策 → 购物车与服务。
 *
 * <p>编排原则：</p>
 * <ol>
 *   <li>前一阶段的输出是后一阶段的唯一输入，阶段之间不共享可变状态，便于单独测试与替换；</li>
 *   <li>能用确定性代码解决的阶段（检索、打分）不调模型，模型只出现在"理解"和"表达"两处；</li>
 *   <li>任何阶段失败都不抛给用户：检索为空给放宽建议，比较失败退模板，服务失败只读事实；</li>
 *   <li>每次回答都返回四段轨迹，未参与的阶段显式标 skipped，用户能看出这次是谁在答。</li>
 * </ol>
 */
@Service
public class ShoppingPipeline {
    private static final Logger log = LoggerFactory.getLogger(ShoppingPipeline.class);

    private static final String REQUIREMENT = "REQUIREMENT";
    private static final String SEARCH = "SEARCH";
    private static final String COMPARE = "COMPARE";
    private static final String SERVICE = "SERVICE";

    private final RequirementAgent requirementAgent;
    private final SearchAgent searchAgent;
    private final CompareAgent compareAgent;
    private final ServiceAgent serviceAgent;
    private final AnswerFactGuard factGuard;

    public ShoppingPipeline(RequirementAgent requirementAgent, SearchAgent searchAgent,
                            CompareAgent compareAgent, ServiceAgent serviceAgent,
                            AnswerFactGuard factGuard) {
        this.requirementAgent = requirementAgent;
        this.searchAgent = searchAgent;
        this.compareAgent = compareAgent;
        this.serviceAgent = serviceAgent;
        this.factGuard = factGuard;
    }

    /** @param modelRejected 模型给了答案但未通过事实校验、已被规则回复替换 */
    public record Outcome(String reply, String intent, List<Long> productIds, List<AgentStageView> stages,
                          AgentActionView action, boolean factTrusted, List<String> factIssues,
                          boolean modelRejected, List<AgentToolStep> toolTrace,
                          List<KnowledgeCitation> citations) { }

    /**
     * 导购链路。信息不足时只跑需求理解并追问，不浪费一次检索和一次模型调用。
     */
    public Outcome shopping(Long userId, String message, String intent, KnowledgeService.SearchResult knowledge,
                            ChatLanguageModel model, String comparePrompt) {
        long start = System.currentTimeMillis();
        RequirementAgent.Requirement requirement = requirementAgent.understand(message);
        long requirementMillis = System.currentTimeMillis() - start;
        List<AgentStageView> stages = new ArrayList<>();
        stages.add(new AgentStageView(REQUIREMENT, "需求理解", requirementSummary(requirement),
                requirementMillis, "MODEL".equals(requirement.source()) ? "MODEL" : "RULE", false));

        if (!requirement.complete()) {
            stages.add(AgentStageView.skipped(SEARCH, "商品检索"));
            stages.add(AgentStageView.skipped(COMPARE, "比较决策"));
            stages.add(AgentStageView.skipped(SERVICE, "购物车与服务"));
            return new Outcome(clarifyReply(requirement), intent, List.of(), stages, null, true, List.of(),
                    false, List.of(), knowledge.citations());
        }

        long searchStart = System.currentTimeMillis();
        SearchAgent.Result result = searchAgent.search(requirement, userId);
        stages.add(new AgentStageView(SEARCH, "商品检索",
                result.empty() ? "没有符合条件的在售商品" : "命中 " + result.candidates().size()
                        + " 款（扫描 " + result.scanned() + " 款）· " + result.filter(),
                System.currentTimeMillis() - searchStart, "RULE", false));

        if (result.empty()) {
            stages.add(AgentStageView.skipped(COMPARE, "比较决策"));
            stages.add(AgentStageView.skipped(SERVICE, "购物车与服务"));
            return new Outcome(emptyReply(requirement), intent, List.of(), stages, null, true, List.of(),
                    false, List.of(), knowledge.citations());
        }

        long compareStart = System.currentTimeMillis();
        CompareAgent.Decision decision = compareAgent.decide(message, requirement, result.candidates(),
                model, comparePrompt, factGuard);
        stages.add(new AgentStageView(COMPARE, "比较决策",
                "推荐「" + decision.best().name() + "」· " + (decision.modelUsed() ? "模型生成理由" : "规则理由"),
                System.currentTimeMillis() - compareStart, decision.modelUsed() ? "MODEL" : "RULE", false));

        boolean wantsAction = requirement.bundle() || requirement.wantCart() || requirement.wantOrder();
        ServiceAgent.Bundle bundle = null;
        ServiceAgent.DraftResult draft = null;
        long serviceStart = System.currentTimeMillis();
        if (wantsAction) {
            try {
                bundle = serviceAgent.bundle(requirement, decision.best());
                draft = serviceAgent.draft(userId, requirement, bundle);
                stages.add(new AgentStageView(SERVICE, "购物车与服务",
                        draft == null ? "已生成搭配清单，未生成草稿"
                                : ("ORDER".equals(draft.type()) ? "已生成订单草稿" : "已生成加购草稿"),
                        System.currentTimeMillis() - serviceStart, "RULE", false));
            } catch (RuntimeException exception) {
                log.warn("服务 Agent 生成草稿失败，仅返回推荐: {}", exception.getMessage());
                stages.add(new AgentStageView(SERVICE, "购物车与服务",
                        "草稿生成失败：" + exception.getMessage(),
                        System.currentTimeMillis() - serviceStart, "FALLBACK", false));
            }
        } else {
            stages.add(AgentStageView.skipped(SERVICE, "购物车与服务"));
        }

        String reply = composeReply(decision, bundle, draft);
        List<Long> ids = decision.ranking().stream().map(SearchAgent.Candidate::id).toList();
        return new Outcome(reply, intent, ids, stages, draft == null ? null : draft.action(), true,
                List.of(), decision.modelRejected(), List.of(), knowledge.citations());
    }

    /** 服务链路：订单/售后只跑第 4 个 Agent，其余阶段显式跳过。facts 由调用方采集后复用。 */
    public Outcome service(String message, String intent, String facts, KnowledgeService.SearchResult knowledge,
                           ChatLanguageModel model, String servicePrompt) {
        long start = System.currentTimeMillis();
        ServiceAgent.Answer answer = serviceAgent.answer(message, intent, facts, knowledge, model,
                servicePrompt, factGuard);
        List<AgentStageView> stages = new ArrayList<>();
        stages.add(AgentStageView.skipped(REQUIREMENT, "需求理解"));
        stages.add(AgentStageView.skipped(SEARCH, "商品检索"));
        stages.add(AgentStageView.skipped(COMPARE, "比较决策"));
        stages.add(new AgentStageView(SERVICE, "购物车与服务",
                "已查询订单与售后事实" + (answer.modelUsed() ? " · 模型组织回答" : " · 模板回答"),
                System.currentTimeMillis() - start, answer.modelUsed() ? "MODEL" : "RULE", false));
        return new Outcome(answer.reply(), intent, List.of(), stages, null, true, List.of(),
                answer.modelRejected(), List.of(), knowledge.citations());
    }

    /** 只有服务阶段参与（下单工具链、平台规则问答）：其余三个阶段显式跳过。 */
    public List<AgentStageView> serviceOnlyStages(String summary, String source) {
        List<AgentStageView> stages = new ArrayList<>();
        stages.add(AgentStageView.skipped(REQUIREMENT, "需求理解"));
        stages.add(AgentStageView.skipped(SEARCH, "商品检索"));
        stages.add(AgentStageView.skipped(COMPARE, "比较决策"));
        stages.add(new AgentStageView(SERVICE, "购物车与服务", summary, 0L, source, false));
        return stages;
    }

    private String clarifyReply(RequirementAgent.Requirement requirement) {
        StringBuilder reply = new StringBuilder();
        reply.append(requirement.clarifyQuestion());
        List<String> known = new ArrayList<>();
        if (requirement.budgetMax() != null) known.add("预算 ¥" + money(requirement.budgetMax()) + " 以内");
        if (requirement.scene() != null) known.add("场景 " + requirement.scene());
        if (!requirement.preferences().isEmpty()) known.add("偏好 " + String.join("/", requirement.preferences()));
        if (!known.isEmpty()) reply.append("\n我已记下：").append(String.join(" · ", known)).append("。");
        return reply.toString();
    }

    private String emptyReply(RequirementAgent.Requirement requirement) {
        StringBuilder reply = new StringBuilder("没有找到同时满足条件的在售商品。");
        if (requirement.budgetMax() != null) {
            reply.append("当前筛选含预算 ¥").append(money(requirement.budgetMax())).append(" 以内");
        }
        if (requirement.keyword() != null) {
            reply.append(requirement.budgetMax() != null ? "、" : "当前筛选含关键词「")
                    .append(requirement.keyword()).append("」");
        }
        return reply.append("，可以放宽预算或换个关键词，我再找一轮。").toString();
    }

    private String composeReply(CompareAgent.Decision decision, ServiceAgent.Bundle bundle,
                                ServiceAgent.DraftResult draft) {
        StringBuilder reply = new StringBuilder(decision.narrative());
        // 只有一个候选时 narrative 里没有对比，取舍结论要单独补一句，否则用户看不出"为什么没有第二个选项"
        if (decision.ranking().size() == 1 && decision.tradeoff() != null) {
            reply.append("\n").append(decision.tradeoff());
        }
        if (bundle != null && bundle.hasCompanion()) {
            reply.append("\n\n搭配清单（合计 ¥").append(money(bundle.total())).append("）：");
            for (ServiceAgent.BundleItem item : bundle.items()) {
                reply.append("\n· ").append(item.name()).append(" ¥").append(money(item.price()))
                        .append(" — ").append(item.reason());
            }
            reply.append("\n").append(bundle.reason());
        }
        if (draft != null) {
            reply.append("\n\n").append(draft.summary()).append("\n确认后才会生效。");
        } else if (bundle != null) {
            reply.append("\n\n需要我把这套加入购物车，还是直接生成订单？");
        } else {
            reply.append("\n\n需要我把它加入购物车，还是直接下单？");
        }
        return reply.toString();
    }

    private String requirementSummary(RequirementAgent.Requirement requirement) {
        List<String> parts = new ArrayList<>();
        if (requirement.budgetMax() != null) parts.add("预算 ≤¥" + money(requirement.budgetMax()));
        if (requirement.keyword() != null) parts.add("关键词「" + requirement.keyword() + "」");
        if (requirement.scene() != null) parts.add("场景 " + requirement.scene());
        if (requirement.space() != null) parts.add("空间 " + requirement.space());
        if (!requirement.preferences().isEmpty()) parts.add("偏好 " + String.join("/", requirement.preferences()));
        if (requirement.bundle()) parts.add("要搭配");
        if (requirement.wantOrder()) parts.add("要下单");
        else if (requirement.wantCart()) parts.add("要加购");
        if (!requirement.complete()) parts.add("缺" + String.join("/", requirement.missing()) + "，已追问");
        return parts.isEmpty() ? "未提取到明确条件" : String.join(" · ", parts);
    }

    private String money(BigDecimal value) {
        return value == null ? "0" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
