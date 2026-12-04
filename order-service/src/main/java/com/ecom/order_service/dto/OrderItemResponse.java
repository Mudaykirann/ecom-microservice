package com.ecom.order_service.dto;

import java.math.BigDecimal;

public record OrderItemResponse(
        Long id,
        Long orderId,
        Long productId,
        int quantity,
        BigDecimal priceAtPurchase) {
}
