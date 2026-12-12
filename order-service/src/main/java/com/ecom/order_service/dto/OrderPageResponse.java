package com.ecom.order_service.dto;

import java.util.List;

public record OrderPageResponse(
        List<OrderResponse> orders,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
