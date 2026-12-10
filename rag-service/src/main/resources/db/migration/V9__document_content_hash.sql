-- Prevent duplicate active uploads per tenant.
--
-- content_sha256 is computed by the API before the document row is reserved. The partial unique
-- index makes the check atomic under concurrency. FAILED/DELETED rows are excluded so a failed
-- upload can be retried and offboarded history does not block a new tenant lifecycle.
ALTER TABLE documents
    ADD COLUMN content_sha256 TEXT;

CREATE UNIQUE INDEX documents_tenant_content_hash_active_idx
    ON documents (tenant_id, content_sha256)
    WHERE content_sha256 IS NOT NULL
      AND status NOT IN ('DELETED', 'FAILED');
