package com.ecom.order_service.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.ecom.order_service.model.IdempotencyId;
import com.ecom.order_service.model.IdempotencyRecord;

import java.time.Instant;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@Repository
public interface IdempotencyRepository extends JpaRepository<IdempotencyRecord, IdempotencyId> {

    @Modifying
    @Query(value = """
            INSERT INTO idempotency_records (
                idempotency_key, operation_type, request_hash, status, created_at
            )
            VALUES (:key, :operationType, :requestHash, 'IN_PROGRESS', CURRENT_TIMESTAMP)
            ON CONFLICT (idempotency_key, operation_type) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("key") String key,
            @Param("operationType") String operationType,
            @Param("requestHash") String requestHash);

    @Modifying
    @Query("DELETE FROM IdempotencyRecord r WHERE r.createdAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
