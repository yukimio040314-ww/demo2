package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.InvoiceRequests;
import com.example.mall.entity.Invoice;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.InvoiceService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/invoices")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class InvoiceController {
    private final InvoiceService service;

    public InvoiceController(InvoiceService service) { this.service = service; }

    @PostMapping
    public Result<Invoice> apply(@Valid @RequestBody InvoiceRequests.Apply request) {
        return Result.success(service.apply(UserContext.userId(), request));
    }

    @GetMapping("/mine")
    public Result<List<Invoice>> mine() { return Result.success(service.mine(UserContext.userId())); }

    @GetMapping
    @RequireRole("ADMIN")
    public Result<List<Invoice>> list(@RequestParam(required = false) String status) {
        return Result.success(service.list(status));
    }

    @PostMapping("/{id}/issue")
    @RequireRole("ADMIN")
    public Result<Invoice> issue(@PathVariable Long id) { return Result.success(service.issue(id)); }

    @PostMapping("/{id}/reject")
    @RequireRole("ADMIN")
    public Result<Invoice> reject(@PathVariable Long id, @Valid @RequestBody InvoiceRequests.Reason request) {
        return Result.success(service.reject(id, request.reason()));
    }

    @PostMapping("/{id}/void")
    @RequireRole("ADMIN")
    public Result<Invoice> voidInvoice(@PathVariable Long id, @Valid @RequestBody InvoiceRequests.Reason request) {
        return Result.success(service.voidInvoice(id, request.reason()));
    }
}
