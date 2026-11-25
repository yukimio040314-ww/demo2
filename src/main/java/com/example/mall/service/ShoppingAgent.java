package com.example.mall.service;

import dev.langchain4j.service.UserMessage;

public interface ShoppingAgent {
    String chat(@UserMessage String message);
}
