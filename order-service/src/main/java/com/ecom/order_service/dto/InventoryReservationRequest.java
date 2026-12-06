package com.ecom.order_service.dto;

public record InventoryReservationRequest(Long orderId, Long orderItemId, int quantity) {
}
