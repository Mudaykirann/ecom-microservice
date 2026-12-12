package com.ecom.order_service.dto;

import jakarta.validation.constraints.Positive;

public record UpdateOrderItemRequest(
        @Positive(message = "Quantity must be greater than zero") int quantity) {
}
