package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("sys_user")
public class User {
    @TableId(type = IdType.AUTO) private Long id;
    private String username;
    /** 口令哈希只用于服务端校验，任何情况下不得序列化到接口响应。 */
    @JsonIgnore private String password;
    private String nickname;
    private String role;
    /** 个性化推荐开关：1 开启、0 关闭；关闭后推荐退回热门榜，不再读取足迹。 */
    private Integer personalizationEnabled;
    private String phone;
    private String email;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
