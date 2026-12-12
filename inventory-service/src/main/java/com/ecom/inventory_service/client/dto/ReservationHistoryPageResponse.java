package com.ecom.inventory_service.client.dto;

import java.util.List;

public record ReservationHistoryPageResponse(
        List<ReservationHistoryResponse> reservations,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
