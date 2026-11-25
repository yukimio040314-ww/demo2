package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.TradeRequests;
import com.example.mall.entity.CartItem;
import com.example.mall.entity.Product;
import com.example.mall.mapper.CartItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.CartItemView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.List;

@Service
public class CartService {
    private final CartItemMapper cartMapper;
    private final ProductMapper productMapper;
    private final UserBehaviorService behaviorService;
    public CartService(CartItemMapper cartMapper, ProductMapper productMapper, UserBehaviorService behaviorService) { this.cartMapper = cartMapper; this.productMapper = productMapper; this.behaviorService = behaviorService; }

    public List<CartItemView> list(Long userId) {
        return cartMapper.selectList(new LambdaQueryWrapper<CartItem>().eq(CartItem::getUserId, userId).orderByDesc(CartItem::getId)).stream().map(this::toView).toList();
    }

    @Transactional
    public CartItemView save(Long userId, TradeRequests.CartSave request) {
        Product product = productMapper.selectById(request.productId());
        if (product == null || product.getStatus() != 1) throw new BusinessException("商品不可购买");
        CartItem item = cartMapper.selectOne(new LambdaQueryWrapper<CartItem>().eq(CartItem::getUserId, userId).eq(CartItem::getProductId, request.productId()));
        int quantity = request.quantity() + (item == null ? 0 : item.getQuantity());
        if (quantity > product.getStock()) throw new BusinessException("库存不足");
        if (item == null) { item = new CartItem(); item.setUserId(userId); item.setProductId(request.productId()); item.setSelected(1); }
        item.setQuantity(quantity);
        if (item.getId() == null) cartMapper.insert(item); else cartMapper.updateById(item);
        behaviorService.record(userId, product.getId(), "CART", "{\"quantity\":" + request.quantity() + "}");
        return toView(item);
    }

    @Transactional
    public CartItemView updateQuantity(Long userId, Long id, TradeRequests.CartUpdate request) {
        CartItem item = ownedItem(userId, id); Product product = productMapper.selectById(item.getProductId());
        if (product == null || product.getStatus() != 1) throw new BusinessException("商品不可购买");
        if (request.quantity() > product.getStock()) throw new BusinessException("库存不足");
        item.setQuantity(request.quantity()); cartMapper.updateById(item); return toView(item);
    }

    public void delete(Long userId, Long id) { cartMapper.deleteById(ownedItem(userId, id).getId()); }
    public void select(Long userId, Long id, boolean selected) { CartItem item = ownedItem(userId, id); item.setSelected(selected ? 1 : 0); cartMapper.updateById(item); }
    private CartItem ownedItem(Long userId, Long id) { CartItem item = cartMapper.selectById(id); if (item == null) throw new BusinessException(404, "购物车项不存在"); if (!userId.equals(item.getUserId())) throw new BusinessException(403, "无权操作该购物车项"); return item; }
    private CartItemView toView(CartItem item) { Product product = productMapper.selectById(item.getProductId()); String name = product == null ? "商品已失效" : product.getName(); String image = product == null ? null : product.getMainImage(); BigDecimal price = product == null ? BigDecimal.ZERO : product.getPrice(); Integer stock = product == null ? 0 : product.getStock(); return new CartItemView(item.getId(), item.getProductId(), name, image, price, item.getQuantity(), item.getSelected(), stock, price.multiply(BigDecimal.valueOf(item.getQuantity()))); }
}
