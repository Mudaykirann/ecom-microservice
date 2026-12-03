package com.ecom.inventory_service.client.dto;

public record InventoryResponse(
        Long id,
        Long productId,
        int stockQuantity,
        int reservedQuantity,
        int availableQuantity) {
}
