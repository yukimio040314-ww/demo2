package com.example.mall.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AiRequest(@Size(max = 64) String conversationId, @NotBlank @Size(max = 1000) String message) { }
