package com.ecom.order_service.model;

import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Embeddable
@Data
@NoArgsConstructor
@AllArgsConstructor
public class IdempotencyId implements Serializable {
    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "operation_type", nullable = false)
    private String operationType;
}
