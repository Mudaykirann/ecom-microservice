package com.ecom.inventory_service.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.ecom.inventory_service.model.Inventory;

@Repository
public interface InventoryRepository extends JpaRepository<Inventory, Long> {
    Optional<Inventory> findByProductId(Long productId);

    boolean existsByProductId(Long productId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE inventory
            SET reserved_quantity = reserved_quantity + :quantity,
                version = COALESCE(version, 0) + 1
            WHERE product_id = :productId
              AND :quantity > 0
              AND stock_quantity - reserved_quantity >= :quantity
            """, nativeQuery = true)
    int reserveStock(
            @Param("productId") Long productId,
            @Param("quantity") int quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE inventory
            SET stock_quantity = stock_quantity - :quantity,
                reserved_quantity = reserved_quantity - :quantity,
                version = COALESCE(version, 0) + 1
            WHERE product_id = :productId
              AND :quantity > 0
              AND stock_quantity >= :quantity
              AND reserved_quantity >= :quantity
            """, nativeQuery = true)
    int commitReservedStock(
            @Param("productId") Long productId,
            @Param("quantity") int quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE inventory
            SET reserved_quantity = reserved_quantity - :quantity,
                version = COALESCE(version, 0) + 1
            WHERE product_id = :productId
              AND :quantity > 0
              AND reserved_quantity >= :quantity
            """, nativeQuery = true)
    int releaseReservedStock(
            @Param("productId") Long productId,
            @Param("quantity") int quantity);
}