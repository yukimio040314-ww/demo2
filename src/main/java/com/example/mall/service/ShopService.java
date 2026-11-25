package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.dto.ShopRequests;
import com.example.mall.entity.Shop;
import com.example.mall.entity.User;
import com.example.mall.mapper.ShopMapper;
import com.example.mall.mapper.UserMapper;
import com.example.mall.vo.ShopApplyView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 店铺入驻：用户自助申请，管理员审核通过后把角色升级为商家。
 *
 * <p>角色是单值字段，升级后该账号仍然是买家（下单接口对 BUYER/SELLER 一视同仁），
 * 只是多了一个工作台入口。一个用户保留一条申请记录，被拒后重新申请复用同一行。</p>
 */
@Service
public class ShopService {
    private final ShopMapper shopMapper;
    private final UserMapper userMapper;
    private final AuditService auditService;

    public ShopService(ShopMapper shopMapper, UserMapper userMapper, AuditService auditService) {
        this.shopMapper = shopMapper;
        this.userMapper = userMapper;
        this.auditService = auditService;
    }

    @Transactional
    public ShopApplyView apply(Long userId, ShopRequests.Apply request) {
        User user = userMapper.selectById(userId);
        if (user == null) throw new BusinessException(401, "请先登录");
        if (!"BUYER".equals(user.getRole())) throw new BusinessException("当前身份无需申请开店");
        Shop existing = shopMapper.selectOne(new LambdaQueryWrapper<Shop>().eq(Shop::getSellerId, userId));
        if (existing != null && "PENDING".equals(existing.getStatus())) throw new BusinessException("申请正在审核中，请耐心等待");
        if (existing != null && "ACTIVE".equals(existing.getStatus())) throw new BusinessException("店铺已开通，无需重复申请");
        if (existing == null) {
            Shop shop = new Shop();
            shop.setSellerId(userId);
            shop.setName(request.name().trim());
            shop.setDescription(trimToNull(request.description()));
            shop.setStatus("PENDING");
            try {
                shopMapper.insert(shop);
            } catch (DataIntegrityViolationException exception) {
                // 并发重复提交由唯一键 uk_shop_seller 兜底
                throw new BusinessException("申请正在审核中，请耐心等待");
            }
        } else {
            shopMapper.reopen(existing.getId(), request.name().trim(), trimToNull(request.description()));
        }
        return mine(userId);
    }

    public ShopApplyView mine(Long userId) {
        Shop shop = shopMapper.selectOne(new LambdaQueryWrapper<Shop>().eq(Shop::getSellerId, userId));
        User user = userMapper.selectById(userId);
        return new ShopApplyView(shop, user == null ? null : user.getRole());
    }

    public PageResult<Shop> page(int page, int size, String status) {
        LambdaQueryWrapper<Shop> wrapper = new LambdaQueryWrapper<Shop>()
                .eq(status != null && !status.isBlank(), Shop::getStatus, status)
                .orderByDesc(Shop::getId);
        return PageResult.of(shopMapper.selectPage(
                new Page<>(Math.max(1, page), Math.min(Math.max(1, size), 100)), wrapper));
    }

    /**
     * 审核：只有待审核能流转。通过时同步升级角色，角色已被改动则整笔回滚，
     * 避免出现"店铺已开通但账号不是商家"的中间态。
     */
    @Transactional
    public void audit(Long operatorId, Long shopId, boolean approved, String remark) {
        Shop shop = shopMapper.selectById(shopId);
        if (shop == null) throw new BusinessException(404, "店铺申请不存在");
        if (shopMapper.auditIfPending(shopId, approved ? "ACTIVE" : "REJECTED", remark, operatorId) != 1) {
            throw new BusinessException("该申请已处理，请勿重复审核");
        }
        if (approved) {
            int changed = userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getId, shop.getSellerId())
                    .eq(User::getRole, "BUYER")
                    .set(User::getRole, "SELLER"));
            if (changed != 1) throw new BusinessException("申请人当前身份不是普通买家，无法升级为商家");
        }
        auditService.record("SHOP_AUDIT", "SHOP", shopId,
                "approved=" + approved + ", sellerId=" + shop.getSellerId() + ", remark=" + remark);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
