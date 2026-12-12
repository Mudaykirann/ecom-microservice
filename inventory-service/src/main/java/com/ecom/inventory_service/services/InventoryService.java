package com.ecom.inventory_service.services;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import feign.FeignException;

import com.ecom.inventory_service.client.ProductClient;
import com.ecom.inventory_service.client.dto.InventoryMapper;
import com.ecom.inventory_service.client.dto.InventoryRequest;
import com.ecom.inventory_service.client.dto.InventoryResponse;
import com.ecom.inventory_service.client.dto.ReservationHistoryPageResponse;
import com.ecom.inventory_service.client.dto.ReservationHistoryResponse;
import com.ecom.inventory_service.client.dto.ReservationState;
import com.ecom.inventory_service.exception.InsufficientOrMissingStockException;
import com.ecom.inventory_service.model.Inventory;
import com.ecom.inventory_service.model.InventoryReservation;
import com.ecom.inventory_service.model.InventoryReservationOperation;
import com.ecom.inventory_service.repository.InventoryRepository;
import com.ecom.inventory_service.repository.InventoryReservationRepository;
import com.ecom.inventory_service.repository.InventoryReservationOperationRepository;

import jakarta.transaction.Transactional;

@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ProductClient productClient;
    private final InventoryMapper inventoryMapper;
    private final InventoryReservationRepository inventoryReservationRepository;
    private final InventoryReservationOperationRepository reservationOperationRepository;
    private final ObjectMapper objectMapper;

    public InventoryService(InventoryRepository inventoryRepository, ProductClient productClient,
            InventoryMapper inventoryMapper, InventoryReservationRepository inventoryReservationRepository,
            InventoryReservationOperationRepository reservationOperationRepository, ObjectMapper objectMapper) {
        this.inventoryRepository = inventoryRepository;
        this.productClient = productClient;
        this.inventoryMapper = inventoryMapper;
        this.inventoryReservationRepository = inventoryReservationRepository;
        this.reservationOperationRepository = reservationOperationRepository;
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
                .findByOrderIdAndOrderItemIdForUpdate(orderId, orderItemId)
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
                .findByOrderIdAndOrderItemIdForUpdate(orderId, orderItemId)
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
    public InventoryResponse updateReservationQuantity(
            String idempotencyKey, Long orderId, Long orderItemId, int quantity)
            throws InsufficientOrMissingStockException {
        validateIdempotencyKey(idempotencyKey);
        validatePositiveReservationReference(orderId, "Order id");
        validatePositiveReservationReference(orderItemId, "Order item id");
        validatePositiveQuantity(quantity);

        String requestHash = hashReservationQuantityRequest(orderId, orderItemId, quantity);
        int inserted = reservationOperationRepository.insertIfAbsent(idempotencyKey, requestHash);
        if (inserted == 0) {
            InventoryReservationOperation existing = reservationOperationRepository.findById(idempotencyKey)
                    .orElseThrow(() -> new IllegalStateException("Reservation operation disappeared"));
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new IllegalStateException("Idempotency-Key was already used with a different request");
            }
            if (existing.getResponseBody() == null) {
                throw new IllegalStateException("Reservation operation is still being processed");
            }
            return deserializeInventoryResponse(existing.getResponseBody());
        }
        if (inserted != 1) {
            throw new IllegalStateException("Unexpected result while claiming reservation operation");
        }

        InventoryReservation reservation = inventoryReservationRepository
                .findByOrderIdAndOrderItemIdForUpdate(orderId, orderItemId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Reservation not found for orderId: " + orderId + " and orderItemId: " + orderItemId));
        if (reservation.getState() != ReservationState.RESERVED) {
            throw new IllegalStateException(
                    "Only RESERVED inventory can be adjusted for orderId: " + orderId
                            + " and orderItemId: " + orderItemId);
        }

        int difference = quantity - reservation.getQuantity();
        if (difference > 0) {
            int updatedRows = inventoryRepository.reserveStock(reservation.getProductId(), difference);
            if (updatedRows == 0) {
                throw new InsufficientOrMissingStockException(reservation.getProductId(), difference);
            }
        } else if (difference < 0) {
            int updatedRows = inventoryRepository.releaseReservedStock(reservation.getProductId(), -difference);
            if (updatedRows == 0) {
                throw new IllegalStateException("Reserved inventory could not be reduced safely");
            }
        }

        reservation.setQuantity(quantity);
        inventoryReservationRepository.save(reservation);

        InventoryResponse response = inventoryMapper.toResponse(findInventory(reservation.getProductId()));
        InventoryReservationOperation operation = reservationOperationRepository.findById(idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Reservation operation record disappeared"));
        operation.setResponseBody(serialize(response));
        reservationOperationRepository.save(operation);
        return response;
    }

    public ReservationHistoryPageResponse getReservationHistory(
            Long orderId, Long productId, ReservationState state, int page, int size) {
        if (orderId != null) {
            validatePositiveReservationReference(orderId, "Order id");
        }
        if (productId != null) {
            validatePositiveReservationReference(productId, "Product id");
        }
        validatePage(page, size);
        Page<InventoryReservation> result = inventoryReservationRepository.search(
                orderId,
                productId,
                state,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")
                        .and(Sort.by(Sort.Direction.DESC, "reservationId"))));

        List<ReservationHistoryResponse> reservations = result.getContent().stream()
                .map(reservation -> new ReservationHistoryResponse(
                        reservation.getReservationId(),
                        reservation.getOrderId(),
                        reservation.getOrderItemId(),
                        reservation.getProductId(),
                        reservation.getQuantity(),
                        reservation.getState(),
                        reservation.getCreatedAt()))
                .toList();

        return new ReservationHistoryPageResponse(
                reservations,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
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

    private void validatePage(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page must not be negative");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Page size must be between 1 and 100");
        }
    }

    private String hashReservationQuantityRequest(Long orderId, Long orderItemId, int quantity) {
        String request = orderId + ":" + orderItemId + ":" + quantity;
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(request.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private InventoryResponse deserializeInventoryResponse(String responseBody) {
        try {
            return objectMapper.readValue(responseBody, InventoryResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to read saved reservation operation response", e);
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
