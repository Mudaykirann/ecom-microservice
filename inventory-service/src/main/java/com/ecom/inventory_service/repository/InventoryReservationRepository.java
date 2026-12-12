package com.ecom.inventory_service.repository;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.ecom.inventory_service.client.dto.ReservationState;
import com.ecom.inventory_service.model.InventoryReservation;

import jakarta.persistence.LockModeType;

@Repository
public interface InventoryReservationRepository extends JpaRepository<InventoryReservation, Long> {

    Optional<InventoryReservation> findByIdempotencyKey(String idempotencyKey);

    Optional<InventoryReservation> findByOrderIdAndOrderItemId(Long orderId, Long orderItemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM InventoryReservation r
            WHERE r.orderId = :orderId AND r.orderItemId = :orderItemId
            """)
    Optional<InventoryReservation> findByOrderIdAndOrderItemIdForUpdate(
            @Param("orderId") Long orderId,
            @Param("orderItemId") Long orderItemId);

    @Query("""
            SELECT r FROM InventoryReservation r
            WHERE (:orderId IS NULL OR r.orderId = :orderId)
              AND (:productId IS NULL OR r.productId = :productId)
              AND (:state IS NULL OR r.state = :state)
            """)
    Page<InventoryReservation> search(
            @Param("orderId") Long orderId,
            @Param("productId") Long productId,
            @Param("state") ReservationState state,
            Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE InventoryReservation r
               SET r.state = :newState
             WHERE r.orderId = :orderId
               AND r.orderItemId = :orderItemId
               AND r.state = :expectedState
            """)
    int changeReservationState(
            @Param("orderId") Long orderId,
            @Param("orderItemId") Long orderItemId,
            @Param("expectedState") ReservationState expectedState,
            @Param("newState") ReservationState newState);
}
