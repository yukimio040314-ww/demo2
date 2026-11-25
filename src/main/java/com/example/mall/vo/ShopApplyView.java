package com.example.mall.vo;

import com.example.mall.entity.Shop;

/**
 * 我的店铺状态：shop 为 null 表示还没提交过申请。
 *
 * @param role 当前账号角色。审核通过后库里的 role 已是 SELLER，前端据此刷新本地身份，
 *             不需要用户重新登录（鉴权每次都读库）。
 */
public record ShopApplyView(Shop shop, String role) { }
