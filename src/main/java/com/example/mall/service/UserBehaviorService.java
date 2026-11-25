package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.UserBehavior;
import com.example.mall.mapper.UserBehaviorMapper;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserBehaviorService {
    private final UserBehaviorMapper behaviorMapper;

    public UserBehaviorService(UserBehaviorMapper behaviorMapper) {
        this.behaviorMapper = behaviorMapper;
    }

    public void record(Long userId, Long productId, String behaviorType, String metadata) {
        if (userId == null) return;
        UserBehavior behavior = new UserBehavior();
        behavior.setUserId(userId);
        behavior.setProductId(productId);
        behavior.setBehaviorType(behaviorType);
        behavior.setMetadata(metadata);
        behaviorMapper.insert(behavior);
    }

    public List<UserBehavior> recent(Long userId, int limit) {
        return behaviorMapper.selectList(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .orderByDesc(UserBehavior::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 50))));
    }
}
