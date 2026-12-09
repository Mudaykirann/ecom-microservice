package com.ecom.inventory_service.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.ecom.inventory_service.client.dto.ReservationState;
import com.ecom.inventory_service.model.InventoryReservation;

@Repository
public interface InventoryReservationRepository extends JpaRepository<InventoryReservation, Long> {

    Optional<InventoryReservation> findByIdempotencyKey(String idempotencyKey);

    Optional<InventoryReservation> findByOrderIdAndOrderItemId(Long orderId, Long orderItemId);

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
