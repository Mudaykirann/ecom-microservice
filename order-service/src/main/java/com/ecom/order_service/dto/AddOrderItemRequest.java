package com.ecom.order_service.dto;

import jakarta.validation.constraints.*;

public record AddOrderItemRequest(
        @NotNull(message = "Product ID is required") @Positive(message = "Product ID must be positive") Long productId,

        @NotNull(message = "Stock quantity is required") @Min(value = 0, message = "Stock quantity cannot be negative") Integer quantity) {
}
