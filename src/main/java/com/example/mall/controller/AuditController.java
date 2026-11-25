package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.entity.AuditLog;
import com.example.mall.security.RequireRole;
import com.example.mall.service.AuditService;
import com.example.mall.vo.AuditChainReport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/audit-logs")
@RequireRole("ADMIN")
public class AuditController {
    private final AuditService service;

    public AuditController(AuditService service) { this.service = service; }

    @GetMapping
    public Result<PageResult<AuditLog>> page(@RequestParam(required = false) String action,
                                             @RequestParam(required = false) Long actorId,
                                             @RequestParam(required = false) String targetType,
                                             @RequestParam(defaultValue = "1") long page,
                                             @RequestParam(defaultValue = "20") long size) {
        return Result.success(service.page(action, actorId, targetType, page, size));
    }

    @GetMapping("/verify")
    public Result<AuditChainReport> verify() { return Result.success(service.verifyChain()); }
}
