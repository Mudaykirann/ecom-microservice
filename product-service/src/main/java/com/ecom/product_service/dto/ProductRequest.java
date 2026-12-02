package com.ecom.product_service.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ProductRequest(
        @NotBlank(message = "Product name is required") @Size(max = 100, message = "Product name must not exceed 100 characters") String productName,

        @Size(max = 500, message = "Product description must not exceed 500 characters") String productDescription,

        @NotNull(message = "Product price is required") @Min(value = 0, message = "Product price cannot be negative") Integer productPrice) {
}
