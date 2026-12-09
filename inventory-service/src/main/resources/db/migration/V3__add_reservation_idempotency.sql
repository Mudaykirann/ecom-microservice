ALTER TABLE inventory_reservations
    ADD COLUMN idempotency_key VARCHAR(255),
    ADD COLUMN response_body TEXT;

CREATE UNIQUE INDEX uq_inventory_reservation_idempotency_key
    ON inventory_reservations (idempotency_key);
