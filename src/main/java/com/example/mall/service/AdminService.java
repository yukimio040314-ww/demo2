package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.dto.AdminRequests;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.User;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.mapper.UserMapper;
import com.example.mall.vo.AdminUserView;
import com.example.mall.vo.DashboardStats;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;

@Service
public class AdminService {
    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final TradeOrderMapper orderMapper;
    private final ProductCacheService productCacheService;
    private final AuditService auditService;
    private final AnalyticsService analyticsService;
    private final LogisticsService logisticsService;
    public AdminService(UserMapper userMapper, ProductMapper productMapper, TradeOrderMapper orderMapper, ProductCacheService productCacheService, AuditService auditService, AnalyticsService analyticsService, LogisticsService logisticsService) { this.userMapper = userMapper; this.productMapper = productMapper; this.orderMapper = orderMapper; this.productCacheService = productCacheService; this.auditService = auditService; this.analyticsService = analyticsService; this.logisticsService = logisticsService; }
    /** 平台概况：全部用聚合 SQL，不把用户、商品、订单行读进内存。 */
    public DashboardStats dashboard() {
        BigDecimal paid = orderMapper.sumPaidAmount();
        long paidOrders = orderMapper.countPaid();
        // 营业收入 = 实收 − 实退，退款额取退款流水，不再从售后状态反推
        return new DashboardStats(userMapper.countAll(), userMapper.countByRole("SELLER"),
                productMapper.countAll(), orderMapper.countAll(),
                paid == null ? BigDecimal.ZERO : paid,
                analyticsService.ofPlatform(paid, paidOrders));
    }
    /** 用户、商品、订单三个列表统一分页：数据量起来后不再整表下发。 */
    public PageResult<AdminUserView> users(int page, int size, String keyword, String role) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>()
                .eq(role != null && !role.isBlank(), User::getRole, role)
                .and(keyword != null && !keyword.isBlank(),
                        nested -> nested.like(User::getUsername, keyword).or().like(User::getNickname, keyword))
                .orderByDesc(User::getId);
        return PageResult.of(userMapper.selectPage(page(page, size), wrapper)
                .convert(user -> new AdminUserView(user.getId(), user.getUsername(), user.getNickname(),
                        user.getRole(), user.getPhone(), user.getEmail(), user.getStatus())));
    }
    public void updateRole(Long currentUserId, Long userId, AdminRequests.RoleUpdate request) { if (currentUserId.equals(userId)) throw new BusinessException("不能修改当前管理员的身份"); User user = requireUser(userId); user.setRole(request.role()); userMapper.updateById(user); auditService.record("USER_ROLE_UPDATE", "USER", userId, "role=" + request.role()); }
    public void updateStatus(Long currentUserId, Long userId, int status) { if (currentUserId.equals(userId)) throw new BusinessException("不能停用当前管理员账号"); if (status != 0 && status != 1) throw new BusinessException("账号状态无效"); requireUser(userId); userMapper.update(null, new LambdaUpdateWrapper<User>().eq(User::getId, userId).set(User::getStatus, status)); auditService.record("USER_STATUS_UPDATE", "USER", userId, "status=" + status); }
    public PageResult<Product> products(int page, int size, String keyword, Integer status) {
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>()
                .like(keyword != null && !keyword.isBlank(), Product::getName, keyword)
                .eq(status != null, Product::getStatus, status)
                .orderByDesc(Product::getId);
        return PageResult.of(productMapper.selectPage(page(page, size), wrapper));
    }
    public void auditProduct(Long productId, int status) { if (status != 0 && status != 1) throw new BusinessException("商品状态无效"); if (productMapper.selectById(productId) == null) throw new BusinessException(404, "商品不存在"); productMapper.update(null, new LambdaUpdateWrapper<Product>().eq(Product::getId, productId).set(Product::getStatus, status)); productCacheService.evict(productId); auditService.record("PRODUCT_AUDIT", "PRODUCT", productId, "status=" + status); }
    public PageResult<TradeOrder> orders(int page, int size, String status, String keyword) {
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<TradeOrder>()
                .eq(status != null && !status.isBlank(), TradeOrder::getStatus, status)
                .like(keyword != null && !keyword.isBlank(), TradeOrder::getOrderNo, keyword)
                .orderByDesc(TradeOrder::getId);
        PageResult<TradeOrder> result = PageResult.of(orderMapper.selectPage(page(page, size), wrapper));
        logisticsService.fillTrackingNos(result.getRecords());
        return result;
    }
    private static <T> Page<T> page(int page, int size) { return new Page<>(Math.max(1, page), Math.min(Math.max(1, size), 100)); }
    private User requireUser(Long userId) { User user = userMapper.selectById(userId); if (user == null) throw new BusinessException(404, "用户不存在"); return user; }
}
