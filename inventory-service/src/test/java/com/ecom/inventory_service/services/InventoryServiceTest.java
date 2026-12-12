package com.ecom.inventory_service.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ecom.inventory_service.client.ProductClient;
import com.ecom.inventory_service.client.dto.InventoryMapper;
import com.ecom.inventory_service.client.dto.InventoryResponse;
import com.ecom.inventory_service.client.dto.ReservationState;
import com.ecom.inventory_service.exception.InsufficientOrMissingStockException;
import com.ecom.inventory_service.model.Inventory;
import com.ecom.inventory_service.model.InventoryReservation;
import com.ecom.inventory_service.model.InventoryReservationOperation;
import com.ecom.inventory_service.repository.InventoryRepository;
import com.ecom.inventory_service.repository.InventoryReservationRepository;
import com.ecom.inventory_service.repository.InventoryReservationOperationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    private static final String IDEMPOTENCY_KEY = "reservation-key-1";

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private ProductClient productClient;

    @Mock
    private InventoryMapper inventoryMapper;

    @Mock
    private InventoryReservationRepository inventoryReservationRepository;

    @Mock
    private InventoryReservationOperationRepository reservationOperationRepository;

    @Mock
    private ObjectMapper objectMapper;

    @InjectMocks
    private InventoryService inventoryService;

    @Test
    void reserveStockCreatesReservationAfterAtomicInventoryUpdate() throws Exception {
        Inventory inventory = new Inventory();
        inventory.setProductId(42L);
        inventory.setStockQuantity(10);
        inventory.setReservedQuantity(5);
        when(inventoryReservationRepository.findByIdempotencyKey(IDEMPOTENCY_KEY)).thenReturn(Optional.empty());
        when(inventoryReservationRepository.findByOrderIdAndOrderItemId(100L, 200L)).thenReturn(Optional.empty());
        when(inventoryRepository.reserveStock(42L, 2)).thenReturn(1);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 5, 5);
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);
        when(objectMapper.writeValueAsString(expected)).thenReturn("{\"productId\":42}");

        InventoryResponse result = inventoryService.reserveStock(IDEMPOTENCY_KEY, 42L, 2, 100L, 200L);

        assertEquals(10, result.stockQuantity());
        assertEquals(5, result.reservedQuantity());
        verify(inventoryRepository).reserveStock(42L, 2);
        verify(inventoryReservationRepository).saveAndFlush(any(InventoryReservation.class));
        verify(inventoryRepository, never()).save(any(Inventory.class));
    }

    @Test
    void reserveStockRejectsWhenAtomicUpdateChangesNoRows() {
        when(inventoryReservationRepository.findByIdempotencyKey(IDEMPOTENCY_KEY)).thenReturn(Optional.empty());
        when(inventoryReservationRepository.findByOrderIdAndOrderItemId(100L, 200L)).thenReturn(Optional.empty());
        when(inventoryRepository.reserveStock(42L, 2)).thenReturn(0);

        assertThrows(InsufficientOrMissingStockException.class,
                () -> inventoryService.reserveStock(IDEMPOTENCY_KEY, 42L, 2, 100L, 200L));

        verify(inventoryReservationRepository, never()).saveAndFlush(any(InventoryReservation.class));
    }

    @Test
    void repeatedReservationReturnsSavedResponseWithoutChangingStock() throws Exception {
        InventoryReservation existing = reservation(ReservationState.RESERVED);
        existing.setIdempotencyKey(IDEMPOTENCY_KEY);
        existing.setResponseBody("{\"productId\":42}");
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 5, 5);

        when(inventoryReservationRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existing));
        when(objectMapper.readValue(existing.getResponseBody(), InventoryResponse.class)).thenReturn(expected);

        InventoryResponse result = inventoryService.reserveStock(IDEMPOTENCY_KEY, 42L, 2, 100L, 200L);

        assertEquals(expected, result);
        verify(inventoryRepository, never()).reserveStock(42L, 2);
        verify(inventoryReservationRepository, never()).saveAndFlush(any(InventoryReservation.class));
    }

    @Test
    void reusingReservationKeyWithDifferentRequestIsRejected() {
        InventoryReservation existing = reservation(ReservationState.RESERVED);
        existing.setIdempotencyKey(IDEMPOTENCY_KEY);

        when(inventoryReservationRepository.findByIdempotencyKey(IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existing));

        assertThrows(IllegalStateException.class,
                () -> inventoryService.reserveStock(IDEMPOTENCY_KEY, 42L, 3, 100L, 200L));

        verify(inventoryRepository, never()).reserveStock(42L, 3);
    }

    @Test
    void commitReservationConsumesTheSavedReservation() {
        InventoryReservation reservation = reservation(ReservationState.RESERVED);
        Inventory inventory = inventory();
        InventoryResponse expected = new InventoryResponse(1L, 42L, 8, 0, 8);

        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reservation));
        when(inventoryReservationRepository.changeReservationState(
                100L, 200L, ReservationState.RESERVED, ReservationState.COMMITTED)).thenReturn(1);
        when(inventoryRepository.commitReservedStock(42L, 2)).thenReturn(1);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);

        InventoryResponse result = inventoryService.commitReservation(100L, 200L);

        assertEquals(expected, result);
        verify(inventoryRepository).commitReservedStock(42L, 2);
    }

    @Test
    void repeatedCommitDoesNotConsumeInventoryAgain() {
        InventoryReservation reserved = reservation(ReservationState.RESERVED);
        InventoryReservation committed = reservation(ReservationState.COMMITTED);
        Inventory inventory = inventory();
        InventoryResponse expected = new InventoryResponse(1L, 42L, 8, 0, 8);

        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reserved));
        when(inventoryReservationRepository.findByOrderIdAndOrderItemId(100L, 200L))
                .thenReturn(Optional.of(committed));
        when(inventoryReservationRepository.changeReservationState(
                100L, 200L, ReservationState.RESERVED, ReservationState.COMMITTED)).thenReturn(0);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);

        InventoryResponse result = inventoryService.commitReservation(100L, 200L);

        assertEquals(expected, result);
        verify(inventoryRepository, never()).commitReservedStock(42L, 2);
    }

    @Test
    void releaseReservationReleasesTheSavedReservation() {
        InventoryReservation reservation = reservation(ReservationState.RESERVED);
        Inventory inventory = inventory();
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 0, 10);

        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reservation));
        when(inventoryReservationRepository.changeReservationState(
                100L, 200L, ReservationState.RESERVED, ReservationState.RELEASED)).thenReturn(1);
        when(inventoryRepository.releaseReservedStock(42L, 2)).thenReturn(1);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);

        InventoryResponse result = inventoryService.releaseReservation(100L, 200L);

        assertEquals(expected, result);
        verify(inventoryRepository).releaseReservedStock(42L, 2);
    }

    @Test
    void repeatedReleaseDoesNotChangeInventoryAgain() {
        InventoryReservation reserved = reservation(ReservationState.RESERVED);
        InventoryReservation released = reservation(ReservationState.RELEASED);
        Inventory inventory = inventory();
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 0, 10);

        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reserved));
        when(inventoryReservationRepository.findByOrderIdAndOrderItemId(100L, 200L))
                .thenReturn(Optional.of(released));
        when(inventoryReservationRepository.changeReservationState(
                100L, 200L, ReservationState.RESERVED, ReservationState.RELEASED)).thenReturn(0);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);

        InventoryResponse result = inventoryService.releaseReservation(100L, 200L);

        assertEquals(expected, result);
        verify(inventoryRepository, never()).releaseReservedStock(42L, 2);
    }

    @Test
    void updateReservationQuantityReservesOnlyTheIncrease() throws Exception {
        InventoryReservation reservation = reservation(ReservationState.RESERVED);
        Inventory inventory = inventory();
        inventory.setReservedQuantity(4);
        InventoryReservationOperation operation = new InventoryReservationOperation();
        operation.setIdempotencyKey("update-key");
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 4, 6);

        when(reservationOperationRepository.insertIfAbsent(anyString(), anyString())).thenReturn(1);
        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reservation));
        when(inventoryRepository.reserveStock(42L, 2)).thenReturn(1);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);
        when(reservationOperationRepository.findById("update-key")).thenReturn(Optional.of(operation));
        when(objectMapper.writeValueAsString(expected)).thenReturn("{\"productId\":42}");

        InventoryResponse result = inventoryService.updateReservationQuantity("update-key", 100L, 200L, 4);

        assertEquals(expected, result);
        assertEquals(4, reservation.getQuantity());
        verify(inventoryRepository).reserveStock(42L, 2);
        verify(inventoryReservationRepository).save(reservation);
        verify(reservationOperationRepository).save(operation);
    }

    @Test
    void updateReservationQuantityReleasesOnlyTheDecrease() throws Exception {
        InventoryReservation reservation = reservation(ReservationState.RESERVED);
        reservation.setQuantity(4);
        Inventory inventory = inventory();
        inventory.setReservedQuantity(2);
        InventoryReservationOperation operation = new InventoryReservationOperation();
        operation.setIdempotencyKey("update-key");
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 2, 8);

        when(reservationOperationRepository.insertIfAbsent(anyString(), anyString())).thenReturn(1);
        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reservation));
        when(inventoryRepository.releaseReservedStock(42L, 2)).thenReturn(1);
        when(inventoryRepository.findByProductId(42L)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.toResponse(inventory)).thenReturn(expected);
        when(reservationOperationRepository.findById("update-key")).thenReturn(Optional.of(operation));
        when(objectMapper.writeValueAsString(expected)).thenReturn("{\"productId\":42}");

        InventoryResponse result = inventoryService.updateReservationQuantity("update-key", 100L, 200L, 2);

        assertEquals(expected, result);
        assertEquals(2, reservation.getQuantity());
        verify(inventoryRepository).releaseReservedStock(42L, 2);
        verify(inventoryRepository, never()).reserveStock(42L, 2);
    }

    @Test
    void updateReservationQuantityRejectsIncreaseWhenStockIsInsufficient() {
        InventoryReservation reservation = reservation(ReservationState.RESERVED);
        when(reservationOperationRepository.insertIfAbsent(anyString(), anyString())).thenReturn(1);
        when(inventoryReservationRepository.findByOrderIdAndOrderItemIdForUpdate(100L, 200L))
                .thenReturn(Optional.of(reservation));
        when(inventoryRepository.reserveStock(42L, 2)).thenReturn(0);

        assertThrows(InsufficientOrMissingStockException.class,
                () -> inventoryService.updateReservationQuantity("update-key", 100L, 200L, 4));

        verify(inventoryReservationRepository, never()).save(reservation);
        verify(reservationOperationRepository, never()).save(any(InventoryReservationOperation.class));
    }

    @Test
    void repeatedReservationQuantityUpdateReplaysWithoutChangingStock() throws Exception {
        InventoryReservationOperation operation = new InventoryReservationOperation();
        operation.setRequestHash(reservationQuantityHash(100L, 200L, 4));
        operation.setResponseBody("{\"productId\":42}");
        InventoryResponse expected = new InventoryResponse(1L, 42L, 10, 4, 6);
        when(reservationOperationRepository.insertIfAbsent(anyString(), anyString())).thenReturn(0);
        when(reservationOperationRepository.findById("update-key")).thenReturn(Optional.of(operation));
        when(objectMapper.readValue(operation.getResponseBody(), InventoryResponse.class)).thenReturn(expected);

        InventoryResponse result = inventoryService.updateReservationQuantity("update-key", 100L, 200L, 4);

        assertEquals(expected, result);
        verify(inventoryRepository, never()).reserveStock(42L, 2);
        verify(inventoryRepository, never()).releaseReservedStock(42L, 2);
    }

    @Test
    void reservationQuantityUpdateRejectsConflictingIdempotencyReuse() {
        InventoryReservationOperation operation = new InventoryReservationOperation();
        operation.setRequestHash("different-request-hash");
        when(reservationOperationRepository.insertIfAbsent(anyString(), anyString())).thenReturn(0);
        when(reservationOperationRepository.findById("update-key")).thenReturn(Optional.of(operation));

        assertThrows(IllegalStateException.class,
                () -> inventoryService.updateReservationQuantity("update-key", 100L, 200L, 4));

        verify(inventoryRepository, never()).reserveStock(42L, 2);
        verify(inventoryRepository, never()).releaseReservedStock(42L, 2);
    }

    private InventoryReservation reservation(ReservationState state) {
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(100L);
        reservation.setOrderItemId(200L);
        reservation.setProductId(42L);
        reservation.setQuantity(2);
        reservation.setState(state);
        return reservation;
    }

    private Inventory inventory() {
        Inventory inventory = new Inventory();
        inventory.setProductId(42L);
        inventory.setStockQuantity(10);
        inventory.setReservedQuantity(2);
        return inventory;
    }

    private String reservationQuantityHash(Long orderId, Long orderItemId, int quantity) throws Exception {
        String request = orderId + ":" + orderItemId + ":" + quantity;
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256")
                        .digest(request.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
