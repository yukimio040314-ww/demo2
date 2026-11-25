package com.example.mall.controller;

import com.example.mall.common.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {
    @GetMapping public Result<Map<String, String>> health() { return Result.success(Map.of("status", "UP", "service", "llm-agent-smart-mall")); }
}
