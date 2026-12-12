package com.ecom.inventory_service.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.ecom.inventory_service.model.InventoryReservationOperation;

@Repository
public interface InventoryReservationOperationRepository
        extends JpaRepository<InventoryReservationOperation, String> {

    @Modifying
    @Query(value = """
            INSERT INTO inventory_reservation_operations (idempotency_key, request_hash)
            VALUES (:idempotencyKey, :requestHash)
            ON CONFLICT (idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("requestHash") String requestHash);
}
