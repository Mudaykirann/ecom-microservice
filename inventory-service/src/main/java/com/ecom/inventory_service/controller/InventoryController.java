package com.ecom.inventory_service.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.inventory_service.client.dto.InventoryRequest;
import com.ecom.inventory_service.client.dto.InventoryResponse;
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
            @RequestParam("quantity") int quantity) {
        return ResponseEntity.ok(inventoryService.reserveStock(productId, quantity));
    }

    @PostMapping("/{productId}/commit")
    public ResponseEntity<InventoryResponse> commitReservation(
            @PathVariable Long productId,
            @RequestParam("quantity") int quantity) {
        return ResponseEntity.ok(inventoryService.commitReservation(productId, quantity));
    }

    @PostMapping("/{productId}/release")
    public ResponseEntity<InventoryResponse> releaseReservation(
            @PathVariable Long productId,
            @RequestParam("quantity") int quantity) {
        return ResponseEntity.ok(inventoryService.releaseReservation(productId, quantity));
    }

    @DeleteMapping("/{id}")
    public boolean delete(@PathVariable Long id) {
        return inventoryService.delete(id);
    }
}
