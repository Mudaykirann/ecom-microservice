package com.ecom.inventory_service.client.dto;

import jakarta.validation.constraints.*;

public record InventoryRequest(
                @NotNull(message = "Product ID is required") @Positive(message = "Product ID must be positive") Long productId,

                @NotNull(message = "Stock quantity is required") @Min(value = 0, message = "Stock quantity cannot be negative") Integer stockQuantity,

                @NotNull(message = "Reserved quantity is required") @Min(value = 0, message = "Reserved quantity cannot be negative") Integer reservedQuantity) {
}
