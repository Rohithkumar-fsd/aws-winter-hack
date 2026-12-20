ALTER TABLE delivery_tasks
    ADD COLUMN claim_expires_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_delivery_tasks_claim_expires
    ON delivery_tasks (status, claim_expires_at);

ALTER TABLE donations
    ADD COLUMN idempotency_key VARCHAR(128);

ALTER TABLE donations
    ADD CONSTRAINT uq_donations_actor_idempotency UNIQUE (recorded_by, idempotency_key);
