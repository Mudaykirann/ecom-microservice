package com.ecom.inventory_service.services;

import java.util.NoSuchElementException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import feign.FeignException;

import com.ecom.inventory_service.client.ProductClient;
import com.ecom.inventory_service.client.dto.InventoryMapper;
import com.ecom.inventory_service.client.dto.InventoryRequest;
import com.ecom.inventory_service.client.dto.InventoryResponse;
import com.ecom.inventory_service.client.dto.ReservationState;
import com.ecom.inventory_service.exception.InsufficientOrMissingStockException;
import com.ecom.inventory_service.model.Inventory;
import com.ecom.inventory_service.model.InventoryReservation;
import com.ecom.inventory_service.repository.InventoryRepository;
import com.ecom.inventory_service.repository.InventoryReservationRepository;

import jakarta.transaction.Transactional;

@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ProductClient productClient;
    private final InventoryMapper inventoryMapper;
    private final InventoryReservationRepository inventoryReservationRepository;
    private final ObjectMapper objectMapper;

    public InventoryService(InventoryRepository inventoryRepository, ProductClient productClient,
            InventoryMapper inventoryMapper, InventoryReservationRepository inventoryReservationRepository,
            ObjectMapper objectMapper) {
        this.inventoryRepository = inventoryRepository;
        this.productClient = productClient;
        this.inventoryMapper = inventoryMapper;
        this.inventoryReservationRepository = inventoryReservationRepository;
        this.objectMapper = objectMapper;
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
    public InventoryResponse reserveStock(String idempotencyKey, Long productId, int quantity, Long orderId,
            Long orderItemId)
            throws InsufficientOrMissingStockException {
        validateIdempotencyKey(idempotencyKey);
        validatePositiveQuantity(quantity);
        validatePositiveReservationReference(orderId, "Order id");
        validatePositiveReservationReference(orderItemId, "Order item id");

        InventoryReservation existingByKey = inventoryReservationRepository.findByIdempotencyKey(idempotencyKey)
                .orElse(null);
        if (existingByKey != null) {
            return replayReservation(existingByKey, productId, quantity, orderId, orderItemId);
        }

        if (inventoryReservationRepository.findByOrderIdAndOrderItemId(orderId, orderItemId).isPresent()) {
            throw new IllegalStateException(
                    "A reservation already exists for this order item; retry using its original Idempotency-Key");
        }

        int updatedRows = inventoryRepository.reserveStock(productId, quantity);

        if (updatedRows == 0) {
            throw new InsufficientOrMissingStockException(productId, quantity);
        }

        InventoryReservation inventoryReservation = new InventoryReservation();

        inventoryReservation.setProductId(productId);
        inventoryReservation.setOrderId(orderId);
        inventoryReservation.setOrderItemId(orderItemId);
        inventoryReservation.setQuantity(quantity);
        inventoryReservation.setIdempotencyKey(idempotencyKey);
        inventoryReservation.setState(ReservationState.RESERVED);

        Inventory inventory = findInventory(productId);
        InventoryResponse response = inventoryMapper.toResponse(inventory);
        inventoryReservation.setResponseBody(serialize(response));
        inventoryReservationRepository.saveAndFlush(inventoryReservation);

        return response;
    }

    @Transactional
    public InventoryResponse commitReservation(Long orderId, Long orderItemId) {
        validatePositiveReservationReference(orderId, "Order id");
        validatePositiveReservationReference(orderItemId, "Order item id");

        InventoryReservation reservation = inventoryReservationRepository
                .findByOrderIdAndOrderItemId(orderId, orderItemId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Reservation not found for orderId: " + orderId + " and orderItemId: " + orderItemId));

        if (reservation.getState() == ReservationState.COMMITTED) {
            return inventoryMapper.toResponse(findInventory(reservation.getProductId()));
        }

        if (reservation.getState() == ReservationState.RELEASED) {
            throw new IllegalStateException(
                    "Cannot commit RELEASED reservation for orderId: " + orderId + " and orderItemId: " + orderItemId);
        }

        int updatedRows = inventoryReservationRepository.changeReservationState(
                orderId, orderItemId, ReservationState.RESERVED, ReservationState.COMMITTED);

        if (updatedRows == 0) {
            return handleZeroUpdatedRows(orderId, orderItemId,
                    ReservationState.COMMITTED, ReservationState.RELEASED);
        }

        int inventoryRows = inventoryRepository.commitReservedStock(
                reservation.getProductId(), reservation.getQuantity());
        if (inventoryRows == 0) {
            throw new IllegalStateException(
                    "Reserved inventory could not be committed for orderId: " + orderId
                            + " and orderItemId: " + orderItemId);
        }

        Inventory inventory = findInventory(reservation.getProductId());
        return inventoryMapper.toResponse(inventory);
    }

    @Transactional
    public InventoryResponse releaseReservation(Long orderId, Long orderItemId) {
        validatePositiveReservationReference(orderId, "Order id");
        validatePositiveReservationReference(orderItemId, "Order item id");

        InventoryReservation reservation = inventoryReservationRepository
                .findByOrderIdAndOrderItemId(orderId, orderItemId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Reservation not found for orderId: " + orderId + " and orderItemId: " + orderItemId));

        if (reservation.getState() == ReservationState.RELEASED) {
            return inventoryMapper.toResponse(findInventory(reservation.getProductId()));
        }

        if (reservation.getState() == ReservationState.COMMITTED) {
            throw new IllegalStateException(
                    "Cannot release COMMITTED reservation for orderId: " + orderId + " and orderItemId: "
                            + orderItemId);
        }

        int updatedRows = inventoryReservationRepository.changeReservationState(
                orderId, orderItemId, ReservationState.RESERVED, ReservationState.RELEASED);

        if (updatedRows == 0) {
            return handleZeroUpdatedRows(orderId, orderItemId,
                    ReservationState.RELEASED, ReservationState.COMMITTED);
        }

        int inventoryRows = inventoryRepository.releaseReservedStock(
                reservation.getProductId(), reservation.getQuantity());
        if (inventoryRows == 0) {
            throw new IllegalStateException(
                    "Reserved inventory could not be released for orderId: " + orderId
                            + " and orderItemId: " + orderItemId);
        }

        Inventory inventory = findInventory(reservation.getProductId());
        return inventoryMapper.toResponse(inventory);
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

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        if (idempotencyKey.length() > 255) {
            throw new IllegalArgumentException("Idempotency-Key must not exceed 255 characters");
        }
    }

    private InventoryResponse replayReservation(
            InventoryReservation reservation,
            Long productId,
            int quantity,
            Long orderId,
            Long orderItemId) {
        if (!reservation.getProductId().equals(productId)
                || !reservation.getQuantity().equals(quantity)
                || !reservation.getOrderId().equals(orderId)
                || !reservation.getOrderItemId().equals(orderItemId)) {
            throw new IllegalStateException(
                    "Idempotency-Key was already used with different reservation details");
        }
        if (reservation.getResponseBody() == null) {
            throw new IllegalStateException("Saved reservation has no replay response");
        }
        try {
            return objectMapper.readValue(reservation.getResponseBody(), InventoryResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to read saved reservation response", e);
        }
    }

    private String serialize(InventoryResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to save reservation response", e);
        }
    }

    private void validatePositiveReservationReference(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
    }

    private InventoryResponse handleZeroUpdatedRows(
            Long orderId,
            Long orderItemId,
            ReservationState targetState,
            ReservationState oppositeTerminalState) {

        InventoryReservation latest = inventoryReservationRepository
                .findByOrderIdAndOrderItemId(orderId, orderItemId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Reservation not found for orderId: " + orderId + " and orderItemId: " + orderItemId));

        if (latest.getState() == targetState) {
            return inventoryMapper.toResponse(findInventory(latest.getProductId()));
        }

        if (latest.getState() == oppositeTerminalState) {
            throw new IllegalStateException(
                    "Cannot transition reservation from " + oppositeTerminalState + " to " + targetState
                            + " for orderId: " + orderId + " and orderItemId: " + orderItemId);
        }

        throw new IllegalStateException(
                "Reservation is no longer in RESERVED state for orderId: " + orderId + " and orderItemId: "
                        + orderItemId);
    }
}
