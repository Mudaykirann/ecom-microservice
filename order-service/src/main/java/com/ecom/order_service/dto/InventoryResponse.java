package com.ecom.order_service.dto;

import jakarta.persistence.Column;

public record InventoryResponse(
        @Column(name = "product_id", nullable = false, unique = true) Long productId,

        @Column(name = "stock_quantity", nullable = false) int stockQuantit,

        @Column(name = "reserved_quantity", nullable = false) Integer reservedQuantity) {
}
