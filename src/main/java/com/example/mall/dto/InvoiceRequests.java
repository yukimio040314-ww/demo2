package com.example.mall.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class InvoiceRequests {
    private InvoiceRequests() { }

    /** type: 1 个人 2 企业；企业票必须带税号 */
    public record Apply(@NotBlank @Size(max = 32) String orderNo,
                        @NotNull Integer type,
                        @NotBlank @Size(max = 128) String title,
                        @Size(max = 32) String taxNo,
                        @Email @Size(max = 128) String email) { }

    public record Reason(@NotBlank @Size(max = 255) String reason) { }
}
