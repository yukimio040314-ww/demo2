package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.dto.NlSearchRequest;
import com.example.mall.dto.ProductRequests;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductSpec;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.FootprintService;
import com.example.mall.service.NlSearchService;
import com.example.mall.service.ProductService;
import com.example.mall.service.ProductSpecService;
import com.example.mall.service.ReviewInsightService;
import com.example.mall.service.ReviewService;
import com.example.mall.service.UserBehaviorService;
import com.example.mall.vo.NlSearchResponse;
import com.example.mall.vo.ProductCompareView;
import com.example.mall.vo.ReviewViews;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/products")
public class ProductController {
    private final ProductService productService;
    private final ProductSpecService productSpecService;
    private final UserBehaviorService behaviorService;
    private final NlSearchService nlSearchService;
    private final ReviewService reviewService;
    private final ReviewInsightService reviewInsightService;
    private final FootprintService footprintService;
    public ProductController(ProductService productService, ProductSpecService productSpecService, UserBehaviorService behaviorService, NlSearchService nlSearchService, ReviewService reviewService, ReviewInsightService reviewInsightService, FootprintService footprintService) { this.productService = productService; this.productSpecService = productSpecService; this.behaviorService = behaviorService; this.nlSearchService = nlSearchService; this.reviewService = reviewService; this.reviewInsightService = reviewInsightService; this.footprintService = footprintService; }
    @GetMapping public Result<PageResult<Product>> page(ProductRequests.Query query) { return Result.success(productService.page(query)); }
    /** 自然语言搜索：解析成结构化条件后复用普通分页查询，未登录也可用。 */
    @PostMapping("/nl-search") public Result<NlSearchResponse> nlSearch(@Valid @RequestBody NlSearchRequest request) { return Result.success(nlSearchService.search(request)); }
    /** 结构化对比：按参数名横向对齐，缺失与不可比显式返回。 */
    @GetMapping("/compare") public Result<ProductCompareView> compare(@RequestParam String ids) { return Result.success(productSpecService.compare(ids)); }
    @GetMapping("/{id}/specs") public Result<List<ProductSpec>> specs(@PathVariable Long id) { return Result.success(productSpecService.listByProduct(id)); }
    /** 商品评价区：公开访问，只返回可见评价与口碑汇总。 */
    @GetMapping("/{id}/reviews") public Result<ReviewViews.Page> reviews(@PathVariable Long id, @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) { return Result.success(reviewService.page(id, page, size)); }
    /** 评价要点摘要：按好评/差评聚出高频要点，规则聚类，同一批评价结果恒定。 */
    @GetMapping("/{id}/review-insight") public Result<ReviewViews.Insight> reviewInsight(@PathVariable Long id) { return Result.success(reviewInsightService.insight(id)); }
    /** 详情页同时埋点：原始行为用于分析，足迹投影用于展示与推荐，两者分开管理。 */
    @GetMapping("/{id}") public Result<Product> detail(@PathVariable Long id) { Product product = productService.detail(id); Long userId = UserContext.userId(); behaviorService.record(userId, id, "VIEW", null); footprintService.touch(userId, id); return Result.success(product); }
    @GetMapping("/seller/mine") @RequireRole({"SELLER", "ADMIN"}) public Result<PageResult<Product>> mine(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) { return Result.success(productService.sellerProducts(UserContext.userId(), page, size)); }
    @GetMapping("/manage/{id}") @RequireRole({"SELLER", "ADMIN"}) public Result<Product> manageDetail(@PathVariable Long id) { return Result.success(productService.sellerProduct(UserContext.userId(), id)); }
    @PostMapping @RequireRole({"SELLER", "ADMIN"}) public Result<Product> save(@RequestParam(required = false) Long id, @Valid @RequestBody ProductRequests.Save request) { return Result.success(productService.save(UserContext.userId(), id, request)); }
    @PutMapping("/{id}/status") @RequireRole({"SELLER", "ADMIN"}) public Result<Void> status(@PathVariable Long id, @RequestParam int value) { productService.changeStatus(UserContext.userId(), id, value); return Result.success(); }
    @DeleteMapping("/{id}") @RequireRole({"SELLER", "ADMIN"}) public Result<Void> delete(@PathVariable Long id) { productService.delete(UserContext.userId(), id); return Result.success(); }
}
