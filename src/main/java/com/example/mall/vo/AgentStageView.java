package com.example.mall.vo;

/**
 * 多 Agent 协作链路上的一个阶段。前端据此展示"谁参与了这次回答"。
 *
 * @param name    阶段标识：REQUIREMENT / SEARCH / COMPARE / SERVICE
 * @param label   中文名，前端直接展示
 * @param summary 本阶段产出摘要，一句话，供悬停查看
 * @param millis   本阶段耗时
 * @param source   RULE（确定性规则）/ MODEL（模型参与）/ FALLBACK（模型失败降级）
 * @param skipped  该阶段是否未参与本次请求
 */
public record AgentStageView(String name, String label, String summary, long millis, String source, boolean skipped) {

    public static AgentStageView skipped(String name, String label) {
        return new AgentStageView(name, label, "本次未参与", 0L, "SKIPPED", true);
    }
}
