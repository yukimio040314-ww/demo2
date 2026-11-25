package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.PageResult;
import com.example.mall.entity.AuditLog;
import com.example.mall.mapper.AuditLogMapper;
import com.example.mall.security.LoginUser;
import com.example.mall.security.UserContext;
import com.example.mall.vo.AuditChainReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 操作审计：写入走独立事务（业务回滚不影响留痕），通过单行锁 + 哈希链保证不可悄悄改写。
 * 设计取舍：审计采用显式埋点而非 AOP 切面——调用点少、意图明确，且不引入额外依赖。
 */
@Service
public class AuditService {
    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AuditLogMapper mapper;

    public AuditService(AuditLogMapper mapper) { this.mapper = mapper; }

    /** 以当前登录用户身份记录一条审计（独立事务，业务回滚不丢留痕） */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String action, String targetType, Object targetId, String detail) {
        LoginUser actor = UserContext.get();
        write(actor == null ? 0L : actor.id(), actor == null ? "SYSTEM" : actor.role(),
                action, targetType, targetId == null ? null : String.valueOf(targetId), detail);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long actorId, String actorRole, String action, String targetType, String targetId, String detail) {
        write(actorId, actorRole, action, targetType, targetId, detail);
    }

    private void write(Long actorId, String actorRole, String action, String targetType, String targetId, String detail) {
        try {
            String prev = Objects.requireNonNullElse(mapper.lockHead(), "");
            // 截断到秒：MySQL DATETIME 不保存小数秒，带纳秒参与哈希会导致回读后无法复算
            LocalDateTime createdAt = LocalDateTime.now().withNano(0);
            HttpServletRequest request = currentRequest();
            String ip = clientIp(request);
            String userAgent = truncate(request == null ? null : request.getHeader("User-Agent"), 240);
            String traceId = truncate(request == null ? null : request.getHeader("X-Trace-Id"), 60);

            AuditLog entry = new AuditLog();
            entry.setActorId(actorId);
            entry.setActorRole(actorRole);
            entry.setAction(action);
            entry.setTargetType(targetType);
            entry.setTargetId(targetId);
            entry.setDetail(truncate(detail, 1000));
            entry.setIp(ip);
            entry.setUserAgent(userAgent);
            entry.setTraceId(traceId);
            entry.setPrevHash(prev);
            entry.setHash(digest(prev, actorId, actorRole, action, targetType, targetId, entry.getDetail(), createdAt));
            entry.setCreatedAt(createdAt);
            mapper.insert(entry);
            mapper.updateHead(entry.getHash(), entry.getId());
        } catch (RuntimeException e) {
            // 审计失败不阻断主流程，但必须留痕到应用日志
            log.error("写入操作审计失败, action={}, target={}#{}, actor={}", action, targetType, targetId, actorId, e);
        }
    }

    public PageResult<AuditLog> page(String action, Long actorId, String targetType, long page, long size) {
        long current = Math.max(1, page);
        long pageSize = Math.min(100, Math.max(1, size));
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<AuditLog>()
                .eq(action != null && !action.isBlank(), AuditLog::getAction, action)
                .eq(actorId != null, AuditLog::getActorId, actorId)
                .eq(targetType != null && !targetType.isBlank(), AuditLog::getTargetType, targetType)
                .orderByDesc(AuditLog::getId);
        return PageResult.of(mapper.selectPage(new Page<>(current, pageSize), wrapper));
    }

    /** 逐行重算哈希，定位第一处断点 */
    public AuditChainReport verifyChain() {
        List<AuditLog> rows = mapper.selectList(new LambdaQueryWrapper<AuditLog>().orderByAsc(AuditLog::getId));
        String prev = "";
        for (AuditLog row : rows) {
            boolean linkBroken = !Objects.equals(prev, Objects.requireNonNullElse(row.getPrevHash(), ""));
            boolean digestBroken = !digest(row.getPrevHash(), row.getActorId(), row.getActorRole(), row.getAction(),
                    row.getTargetType(), row.getTargetId(), row.getDetail(), row.getCreatedAt()).equals(row.getHash());
            if (linkBroken || digestBroken) {
                return new AuditChainReport(rows.size(), false, row.getId(), linkBroken ? "链接断裂：上一条哈希与当前记录不一致" : "摘要不符：记录内容已被改动");
            }
            prev = row.getHash();
        }
        String head = Objects.requireNonNullElse(mapper.currentHead(), "");
        boolean headBroken = !rows.isEmpty() && !head.equals(rows.get(rows.size() - 1).getHash());
        if (headBroken) return new AuditChainReport(rows.size(), false, rows.get(rows.size() - 1).getId(), "链头不一致：末尾记录哈希与链头不符");
        return new AuditChainReport(rows.size(), true, null, "校验通过");
    }

    private String digest(String prev, Long actorId, String actorRole, String action, String targetType,
                          String targetId, String detail, LocalDateTime createdAt) {
        String raw = String.join("|",
                Objects.requireNonNullElse(prev, ""),
                String.valueOf(actorId == null ? 0L : actorId),
                Objects.requireNonNullElse(actorRole, ""),
                Objects.requireNonNullElse(action, ""),
                Objects.requireNonNullElse(targetType, ""),
                Objects.requireNonNullElse(targetId, ""),
                Objects.requireNonNullElse(detail, ""),
                createdAt == null ? "" : TS.format(createdAt));
        return sha256(raw);
    }

    private static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    private static String clientIp(HttpServletRequest request) {
        if (request == null) return null;
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return truncate(forwarded.split(",")[0].trim(), 60);
        }
        return truncate(request.getRemoteAddr(), 60);
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
