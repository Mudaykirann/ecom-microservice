package com.ecom.product_service.dto;

public record ProductResponse(
        Long productId,
        String productName,
        String productDescription,
        Integer productPrice) {
}