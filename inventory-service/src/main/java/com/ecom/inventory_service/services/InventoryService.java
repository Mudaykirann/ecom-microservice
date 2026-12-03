package com.ecom.inventory_service.services;

import java.util.NoSuchElementException;

import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;

import feign.FeignException;

import com.ecom.inventory_service.client.ProductClient;
import com.ecom.inventory_service.client.dto.InventoryMapper;
import com.ecom.inventory_service.client.dto.InventoryRequest;
import com.ecom.inventory_service.client.dto.InventoryResponse;
import com.ecom.inventory_service.model.Inventory;
import com.ecom.inventory_service.repository.InventoryRepository;

import jakarta.transaction.Transactional;

@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ProductClient productClient;
    private final InventoryMapper inventoryMapper;

    public InventoryService(InventoryRepository inventoryRepository, ProductClient productClient,
            InventoryMapper inventoryMapper) {
        this.inventoryRepository = inventoryRepository;
        this.productClient = productClient;
        this.inventoryMapper = inventoryMapper;
    }

    public String checkInventory(Long productId) {
        if (productId == null) {
            return "OUT OF STOCK";
        }
        return inventoryRepository.findByProductId(productId)
                .map(inv -> {
                    int ava = inv.getStockQuantity() - inv.getReservedQuantity();
                    return ava > 0 ? "IN STOCK" : "OUT OF STOCK";
                })
                .orElse("OUT OF STOCK");
    }

    public InventoryResponse checkStock(Long productId) {
        Inventory inv = inventoryRepository.findByProductId(productId)
                .orElseThrow(() -> new NoSuchElementException("Inventory not found for productId: " + productId));
        return inventoryMapper.toResponse(inv);
    }

    public InventoryResponse create(InventoryRequest request) {
        if (request.productId() == null) {
            throw new IllegalArgumentException("Product id is required");
        }
        if (inventoryRepository.existsByProductId(request.productId())) {
            throw new IllegalArgumentException("Inventory already exists for product id: " + request.productId());
        }
        validateQuantities(request.stockQuantity(), request.reservedQuantity());
        try {
            productClient.getProductById(request.productId());
        } catch (FeignException.NotFound ex) {
            throw new NoSuchElementException("Product not found with id: " + request.productId());
        }

        Inventory inv = inventoryMapper.toEntity(request);
        Inventory inventory = inventoryRepository.save(inv);
        return inventoryMapper.toResponse(inventory);

    }

    @Transactional
    public InventoryResponse updateByProductId(Long productId, InventoryRequest updated) {
        validateQuantities(updated.stockQuantity(), updated.reservedQuantity());

        Inventory existing = inventoryRepository.findByProductId(productId)
                .orElseThrow(() -> new NoSuchElementException("Inventory not found for productId: " + productId));

        existing.setStockQuantity(updated.stockQuantity());
        existing.setReservedQuantity(updated.reservedQuantity());

        inventoryMapper.updateEntityFromRequest(updated, existing);
        Inventory inventory = inventoryRepository.save(existing);
        return inventoryMapper.toResponse(inventory);
    }

    @Transactional
    public InventoryResponse reserveStock(Long productId, int quantity) {
        validatePositiveQuantity(quantity);
        Inventory inventory = findInventory(productId);

        int available = inventory.getStockQuantity() - inventory.getReservedQuantity();
        if (available < quantity) {
            throw new ResourceAccessException(
                    "Insufficient stock for productId " + productId + ". Available: " + available);
        }

        inventory.setReservedQuantity(inventory.getReservedQuantity() + quantity);
        return inventoryMapper.toResponse(inventoryRepository.save(inventory));
    }

    @Transactional
    public InventoryResponse commitReservation(Long productId, int quantity) {
        validatePositiveQuantity(quantity);
        Inventory inventory = findInventory(productId);
        validateReservedQuantity(inventory, quantity);

        inventory.setReservedQuantity(inventory.getReservedQuantity() - quantity);
        inventory.setStockQuantity(inventory.getStockQuantity() - quantity);
        return inventoryMapper.toResponse(inventoryRepository.save(inventory));
    }

    @Transactional
    public InventoryResponse releaseReservation(Long productId, int quantity) {
        validatePositiveQuantity(quantity);
        Inventory inventory = findInventory(productId);
        validateReservedQuantity(inventory, quantity);

        inventory.setReservedQuantity(inventory.getReservedQuantity() - quantity);
        return inventoryMapper.toResponse(inventoryRepository.save(inventory));
    }

    @Transactional
    public boolean delete(Long id) {
        if (inventoryRepository.existsById(id)) {
            inventoryRepository.deleteById(id);
            return true;
        }
        return false;
    }

    private void validateQuantities(Integer stockQuantity, Integer reservedQuantity) {
        if (stockQuantity < 0) {
            throw new IllegalArgumentException("Stock quantity cannot be negative");
        }
        if (reservedQuantity < 0) {
            throw new IllegalArgumentException("Reserved quantity cannot be negative");
        }
        if (reservedQuantity > stockQuantity) {
            throw new IllegalArgumentException("Reserved quantity cannot exceed stock quantity");
        }
    }

    private Inventory findInventory(Long productId) {
        return inventoryRepository.findByProductId(productId)
                .orElseThrow(() -> new NoSuchElementException("Inventory not found for productId: " + productId));
    }

    private void validatePositiveQuantity(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Reservation quantity must be greater than zero");
        }
    }

    private void validateReservedQuantity(Inventory inventory, int quantity) {
        if (inventory.getReservedQuantity() < quantity) {
            throw new IllegalArgumentException("Cannot adjust more reserved stock than currently reserved");
        }
    }
}
