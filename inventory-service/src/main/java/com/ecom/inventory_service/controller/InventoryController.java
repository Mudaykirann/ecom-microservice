package com.ecom.inventory_service.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.inventory_service.client.dto.InventoryRequest;
import com.ecom.inventory_service.client.dto.InventoryResponse;
import com.ecom.inventory_service.exception.InsufficientOrMissingStockException;
import com.ecom.inventory_service.services.InventoryService;
import java.util.concurrent.CompletableFuture;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/{productId}")
    public ResponseEntity<CompletableFuture<InventoryResponse>> checkInventory(@PathVariable Long productId) {
        return ResponseEntity.ok(CompletableFuture.supplyAsync(() -> inventoryService.checkStock(productId)));
    }

    @PostMapping
    public ResponseEntity<InventoryResponse> create(@RequestBody InventoryRequest inventory) {
        return ResponseEntity.status(HttpStatus.CREATED).body(inventoryService.create(inventory));
    }

    @PutMapping("/{productId}")
    public ResponseEntity<InventoryResponse> update(@PathVariable Long productId,
            @RequestBody InventoryRequest inventory) {
        return ResponseEntity.ok(inventoryService.updateByProductId(productId, inventory));
    }

    @PostMapping("/{productId}/reserve")
    public ResponseEntity<InventoryResponse> reserve(
            @PathVariable Long productId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody ReserveRequest request) throws InsufficientOrMissingStockException {
        return ResponseEntity.ok(inventoryService.reserveStock(
                idempotencyKey, productId, request.quantity(), request.orderId(), request.orderItemId()));
    }

    @PostMapping("/commit")
    public ResponseEntity<InventoryResponse> commitReservation(
            @RequestBody ReservationActionRequest request) {
        return ResponseEntity.ok(inventoryService.commitReservation(request.orderId(), request.orderItemId()));
    }

    @PostMapping("/release")
    public ResponseEntity<InventoryResponse> releaseReservation(
            @RequestBody ReservationActionRequest request) {
        return ResponseEntity.ok(inventoryService.releaseReservation(request.orderId(), request.orderItemId()));
    }

    @DeleteMapping("/{id}")
    public boolean delete(@PathVariable Long id) {
        return inventoryService.delete(id);
    }

    public record ReserveRequest(Long orderId, Long orderItemId, int quantity) {
    }

    public record ReservationActionRequest(Long orderId, Long orderItemId) {
    }
}
