ALTER TABLE delivery_tasks
    ADD COLUMN claim_expires_at TIMESTAMPTZ;

CREATE INDEX idx_delivery_tasks_claim_expires
    ON delivery_tasks (claim_expires_at)
    WHERE status = 'CLAIMED';

ALTER TABLE donations
    ADD COLUMN idempotency_key VARCHAR(128);

ALTER TABLE donations
    ADD CONSTRAINT uq_donations_actor_idempotency UNIQUE (recorded_by, idempotency_key);
