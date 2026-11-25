package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.NotificationService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 站内消息：列表与已读标记，都只作用于当前登录用户自己的消息。 */
@RestController
@RequestMapping("/api/notifications")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class NotificationController {
    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public Result<NotificationService.Inbox> inbox(@RequestParam(defaultValue = "20") int limit) {
        return Result.success(notificationService.inbox(UserContext.userId(), limit));
    }

    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable Long id) {
        notificationService.markRead(UserContext.userId(), id);
        return Result.success();
    }

    @PostMapping("/read-all")
    public Result<Map<String, Integer>> readAll() {
        return Result.success(Map.of("updated", notificationService.markAllRead(UserContext.userId())));
    }
}
