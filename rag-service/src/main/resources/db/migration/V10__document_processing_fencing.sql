-- A processing generation fences stale workers. The lease permits recovery after a crash.
ALTER TABLE documents
    ADD COLUMN processing_token UUID,
    ADD COLUMN processing_generation BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN processing_lease_until TIMESTAMPTZ;

ALTER TABLE documents
    ADD CONSTRAINT documents_processing_generation_check
        CHECK (processing_generation >= 0);

CREATE INDEX documents_processing_lease_idx
    ON documents (processing_lease_until)
    WHERE status = 'PROCESSING';
