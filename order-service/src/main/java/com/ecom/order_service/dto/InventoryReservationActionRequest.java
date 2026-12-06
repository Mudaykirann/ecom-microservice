package com.ecom.order_service.dto;

public record InventoryReservationActionRequest(Long orderId, Long orderItemId) {
}
