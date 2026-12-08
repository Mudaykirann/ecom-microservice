CREATE TABLE idempotency_records (
    idempotency_key VARCHAR2(255) NOT NULL,
    operation_type  VARCHAR2(50)  NOT NULL,
    request_hash    VARCHAR2(64)  NOT NULL,
    status          VARCHAR2(20)  NOT NULL,
    response_status NUMBER(3),
    response_body   CLOB,
    created_at      TIMESTAMP     DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_idempotency_records PRIMARY KEY (idempotency_key, operation_type),
    CONSTRAINT chk_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED'))
);

CREATE INDEX idx_idempotency_created_at ON idempotency_records (created_at);