package com.ecom.inventory_service.client.dto;

import java.time.OffsetDateTime;

public record ReservationHistoryResponse(
        Long reservationId,
        Long orderId,
        Long orderItemId,
        Long productId,
        Integer quantity,
        ReservationState state,
        OffsetDateTime createdAt) {
}
