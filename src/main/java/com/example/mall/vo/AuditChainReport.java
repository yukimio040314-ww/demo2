package com.example.mall.vo;

/** 审计链校验结果：brokenId 为第一处异常记录，校验通过时为 null */
public record AuditChainReport(long total, boolean valid, Long brokenId, String message) { }
