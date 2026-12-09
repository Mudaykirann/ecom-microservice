CREATE TABLE idempotency_records (
    idempotency_key VARCHAR(255) NOT NULL,
    operation_type  VARCHAR(50)  NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    response_status SMALLINT,
    response_body   TEXT,
    created_at      TIMESTAMPTZ  DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_idempotency_records PRIMARY KEY (idempotency_key, operation_type),
    CONSTRAINT chk_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED'))
);

CREATE INDEX idx_idempotency_created_at ON idempotency_records (created_at);