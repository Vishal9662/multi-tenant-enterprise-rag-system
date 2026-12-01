-- Original files live in private S3-compatible object storage; PostgreSQL keeps searchable metadata.
-- Embeddings remain in the tenant-owned chunks table (V2).

ALTER TABLE documents
    ADD COLUMN storage_key TEXT,
    ADD COLUMN failure_reason TEXT;

CREATE UNIQUE INDEX documents_storage_key_key
    ON documents (storage_key)
    WHERE storage_key IS NOT NULL;

ALTER TABLE documents
    ADD CONSTRAINT documents_status_check
    CHECK (status IN (
        'PENDING', 'UPLOADING', 'STORED', 'PROCESSING', 'READY', 'FAILED',
        'DELETE_PENDING', 'DELETED'
    ));

CREATE INDEX documents_tenant_status_created_idx
    ON documents (tenant_id, status, created_at DESC);
