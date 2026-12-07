package com.ecom.order_service.dto;

public record InventoryResponse(
        Long id,
        Long productId,
        int stockQuantity,
        int reservedQuantity,
        int availableQuantity) {
}
