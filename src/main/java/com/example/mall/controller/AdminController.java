package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.AdminRequests;
import com.example.mall.dto.KnowledgeRequests;
import com.example.mall.dto.ReviewRequests;
import com.example.mall.entity.KnowledgeArticle;
import com.example.mall.entity.Product;
import com.example.mall.entity.Shop;
import com.example.mall.entity.TradeOrder;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.AdminService;
import com.example.mall.service.AuditService;
import com.example.mall.service.KnowledgeService;
import com.example.mall.service.ReviewService;
import com.example.mall.service.ShopService;
import com.example.mall.common.PageResult;
import com.example.mall.vo.AdminUserView;
import com.example.mall.vo.DashboardStats;
import com.example.mall.vo.ReviewView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
@RequireRole("ADMIN")
public class AdminController {
    private final AdminService service;
    private final ReviewService reviewService;
    private final KnowledgeService knowledgeService;
    private final AuditService auditService;
    private final ShopService shopService;
    public AdminController(AdminService service, ReviewService reviewService, KnowledgeService knowledgeService, AuditService auditService, ShopService shopService) { this.service = service; this.reviewService = reviewService; this.knowledgeService = knowledgeService; this.auditService = auditService; this.shopService = shopService; }
    @GetMapping("/dashboard") public Result<DashboardStats> dashboard() { return Result.success(service.dashboard()); }
    @GetMapping("/users") public Result<PageResult<AdminUserView>> users(@RequestParam(defaultValue = "1") int page,
                                                                       @RequestParam(defaultValue = "10") int size,
                                                                       @RequestParam(required = false) String keyword,
                                                                       @RequestParam(required = false) String role) {
        return Result.success(service.users(page, size, keyword, role));
    }
    @PutMapping("/users/{id}/role") public Result<Void> updateRole(@PathVariable Long id, @Valid @RequestBody AdminRequests.RoleUpdate request) { service.updateRole(UserContext.userId(), id, request); return Result.success(); }
    @PutMapping("/users/{id}/status") public Result<Void> updateStatus(@PathVariable Long id, @RequestParam int value) { service.updateStatus(UserContext.userId(), id, value); return Result.success(); }
    @GetMapping("/products") public Result<PageResult<Product>> products(@RequestParam(defaultValue = "1") int page,
                                                                       @RequestParam(defaultValue = "10") int size,
                                                                       @RequestParam(required = false) String keyword,
                                                                       @RequestParam(required = false) Integer status) {
        return Result.success(service.products(page, size, keyword, status));
    }
    @PutMapping("/products/{id}/status") public Result<Void> auditProduct(@PathVariable Long id, @RequestParam int value) { service.auditProduct(id, value); return Result.success(); }
    @GetMapping("/orders") public Result<PageResult<TradeOrder>> orders(@RequestParam(defaultValue = "1") int page,
                                                                     @RequestParam(defaultValue = "10") int size,
                                                                     @RequestParam(required = false) String status,
                                                                     @RequestParam(required = false) String keyword) {
        return Result.success(service.orders(page, size, status, keyword));
    }
    /** 店铺入驻审核：只有待审核能流转，通过时同步把账号升级为商家。 */
    @GetMapping("/shops") public Result<PageResult<Shop>> shops(@RequestParam(defaultValue = "1") int page,
                                                              @RequestParam(defaultValue = "10") int size,
                                                              @RequestParam(required = false) String status) {
        return Result.success(shopService.page(page, size, status));
    }
    @PostMapping("/shops/{id}/audit") public Result<Void> auditShop(@PathVariable Long id, @RequestParam boolean approved,
                                                                    @RequestParam(required = false, defaultValue = "") String remark) {
        shopService.audit(UserContext.userId(), id, approved, remark);
        return Result.success();
    }

    @GetMapping("/reviews") public Result<PageResult<ReviewView>> reviews(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) { return Result.success(reviewService.adminPage(page, size)); }
    /** 评价治理：隐藏必须给原因，低评分不构成隐藏理由；操作写审计。 */
    @PutMapping("/reviews/{id}/status") public Result<Void> auditReview(@PathVariable Long id, @Valid @RequestBody ReviewRequests.Status request) { reviewService.changeStatus(UserContext.userId(), id, request.value(), request.reason()); return Result.success(); }

    /** 知识库维护：管理端能看到已下线条目，改完立即对检索生效（检索只认 status=1）。 */
    @GetMapping("/knowledge/articles") public Result<PageResult<KnowledgeArticle>> knowledge(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) { return Result.success(knowledgeService.page(keyword, page, size, true)); }
    @PostMapping("/knowledge/articles") public Result<KnowledgeArticle> createKnowledge(@Valid @RequestBody KnowledgeRequests.Save request) { KnowledgeArticle article = knowledgeService.save(null, request.title(), request.category(), request.content(), request.keywords(), request.priority()); auditService.record("KNOWLEDGE_CREATE", "KNOWLEDGE", article.getId(), "title=" + article.getTitle()); return Result.success(article); }
    @PutMapping("/knowledge/articles/{id}") public Result<KnowledgeArticle> updateKnowledge(@PathVariable Long id, @Valid @RequestBody KnowledgeRequests.Save request) { KnowledgeArticle article = knowledgeService.save(id, request.title(), request.category(), request.content(), request.keywords(), request.priority()); auditService.record("KNOWLEDGE_UPDATE", "KNOWLEDGE", id, "title=" + article.getTitle()); return Result.success(article); }
    /** 下线而非删除：历史引用不能断链。 */
    @PutMapping("/knowledge/articles/{id}/status") public Result<Void> knowledgeStatus(@PathVariable Long id, @RequestParam int value) { knowledgeService.changeStatus(id, value); auditService.record("KNOWLEDGE_STATUS", "KNOWLEDGE", id, "value=" + value); return Result.success(); }
}