package com.ecom.order_service.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import com.ecom.order_service.client.config.InventoryFeignClientConfig;
import com.ecom.order_service.dto.InventoryReservationActionRequest;
import com.ecom.order_service.dto.InventoryReservationQuantityRequest;
import com.ecom.order_service.dto.InventoryReservationRequest;
import com.ecom.order_service.dto.InventoryResponse;

@FeignClient(name = "ECOM-INVENTORY-SERVICE", configuration = InventoryFeignClientConfig.class)
public interface InventoryClient {

        @GetMapping("/api/inventory/{productId}")
        InventoryResponse checkInventory(@PathVariable("productId") Long productId);

        @PutMapping("/api/inventory/{productId}")
        InventoryResponse updateInventory(
                        @PathVariable("productId") Long productId,
                        @RequestBody InventoryResponse inventory);

        @PostMapping("/api/inventory/{productId}/reserve")
        InventoryResponse reserveOrderItem(
                        @RequestHeader("Idempotency-Key") String downstreamKey,
                        @PathVariable("productId") Long productId,
                        @RequestBody InventoryReservationRequest request);

        @PostMapping("/api/inventory/commit")
        InventoryResponse commitOrderItem(@RequestBody InventoryReservationActionRequest request);

        @PostMapping("/api/inventory/release")
        InventoryResponse releaseOrderItem(@RequestBody InventoryReservationActionRequest request);

        @PutMapping("/api/inventory/reservations/{orderId}/{orderItemId}")
        InventoryResponse updateOrderItemReservation(
                        @RequestHeader("Idempotency-Key") String idempotencyKey,
                        @PathVariable("orderId") Long orderId,
                        @PathVariable("orderItemId") Long orderItemId,
                        @RequestBody InventoryReservationQuantityRequest request);
}
