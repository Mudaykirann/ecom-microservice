package com.ecom.order_service.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.ecom.order_service.model.Order;
import com.ecom.order_service.model.OrderStatus;

import jakarta.persistence.LockModeType;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    Page<Order> findByStatus(OrderStatus status, Pageable pageable);

    boolean existsByIdAndOwnerSubject(Long id, String ownerSubject);

    Page<Order> findByOwnerSubject(String ownerSubject, Pageable pageable);

    Page<Order> findByOwnerSubjectAndStatus(String ownerSubject, OrderStatus status, Pageable pageable);

    java.util.Optional<Order> findByIdAndOwnerSubject(Long id, String ownerSubject);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id AND o.ownerSubject = :ownerSubject")
    java.util.Optional<Order> findByIdAndOwnerSubjectForUpdate(
            @Param("id") Long id, @Param("ownerSubject") String ownerSubject);

}
