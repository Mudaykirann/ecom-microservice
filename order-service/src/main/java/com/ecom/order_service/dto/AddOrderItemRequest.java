package com.ecom.order_service.dto;

import jakarta.validation.constraints.*;

public record AddOrderItemRequest(
        @NotNull(message = "Product ID is required") @Positive(message = "Product ID must be positive") Long productId,

        @NotNull(message = "Quantity is required") @Positive(message = "Quantity must be greater than zero") Integer quantity) {
}
