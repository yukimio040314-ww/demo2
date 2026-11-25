package com.example.mall.vo;

/**
 * 一次工具调用记录，用于回答"执行了什么、耗时多少、是否失败"。
 *
 * @param args   入参摘要
 * @param result 结果摘要（截断，避免把整段事实塞进响应）
 */
public record AgentToolStep(String tool, String args, String result, long millis, boolean ok) { }
