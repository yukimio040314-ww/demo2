package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 操作审计记录：每条记录通过 prevHash/hash 串成链，任何一行被改写都会在校验时暴露。 */
@Data
@TableName("audit_log")
public class AuditLog {
    @TableId(type = IdType.AUTO) private Long id;
    private Long actorId;
    private String actorRole;
    private String action;
    private String targetType;
    private String targetId;
    private String detail;
    private String ip;
    private String userAgent;
    private String traceId;
    private String prevHash;
    private String hash;
    private LocalDateTime createdAt;
}
