package com.example.mall.vo;

import java.util.List;

/**
 * @param factTrusted  回复是否通过事实校验；false 表示模型输出被判定为幻觉并已降级为事实渲染
 * @param factIssues   越界项说明，供排查与评测统计使用
 * @param modelRejected 模型给了答案但未通过事实校验，已改用规则回复
 * @param unverifiedClaims 回复里的主观判断措辞（如"更适合""保证"），不阻断，仅供前端提示
 * @param toolTrace    本轮工具调用轨迹，顺序即执行顺序；未调用模型时为空
 * @param pendingAction 待用户确认的写操作，非空时前端应展示确认入口
 * @param citations    命中的平台规则条目，为空时前端不渲染引用区
 * @param stages       多 Agent 协作链路的阶段轨迹，固定 4 条，未参与阶段标记 skipped
 */
public record AiChatResponse(String conversationId, String reply, String intent, List<Long> suggestedProductIds,
                             boolean factTrusted, List<String> factIssues, boolean modelRejected,
                             List<String> unverifiedClaims,
                             List<AgentToolStep> toolTrace, AgentActionView pendingAction,
                             List<KnowledgeCitation> citations, List<AgentStageView> stages) { }
