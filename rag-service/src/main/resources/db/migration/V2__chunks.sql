-- Phase 2: text chunks + embeddings for tenant-scoped retrieval (ADR-0001 pool model with RLS).
--
-- Same checklist as V1__documents.sql: tenant_id UUID NOT NULL as the leading index column, RLS
-- enabled and forced, one policy per command, and the tenant GUC read fail-closed.
--
-- Embedding dimension is fixed at 1536 (decision 2026-11-14, matches OpenAI text-embedding-3-small
-- and most hosted defaults). A different model means a new migration plus a re-embed; the column is
-- never resized in place, because the index would have to be rebuilt anyway.

-- Composite parent key so the foreign key below can carry the tenant. Added rather than declared in
-- V1 because V1 is already applied and migrations are additive.
ALTER TABLE documents
    ADD CONSTRAINT documents_tenant_id_key UNIQUE (tenant_id, id);

CREATE TABLE chunks (
    id          UUID        PRIMARY KEY,
    tenant_id   UUID        NOT NULL,
    document_id UUID        NOT NULL,
    -- Position inside the document; lets ingestion rewrite a document deterministically.
    chunk_index INTEGER     NOT NULL CHECK (chunk_index >= 0),
    content     TEXT        NOT NULL CHECK (length(content) > 0),
    -- Nullable on purpose: a chunk can exist before its embedding is computed (async ingestion).
    token_count INTEGER     CHECK (token_count IS NULL OR token_count >= 0),
    embedding   vector(1536),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- Tenant-carrying foreign key: a chunk cannot reference another tenant's document even if the
    -- caller guesses the document UUID. Referential-integrity checks bypass RLS, so the tenant must
    -- be part of the key itself.
    CONSTRAINT chunks_document_fk FOREIGN KEY (tenant_id, document_id)
        REFERENCES documents (tenant_id, id) ON DELETE CASCADE,
    -- The natural identity of a chunk within a document; also the index for document-scoped reads.
    CONSTRAINT chunks_document_position_key UNIQUE (tenant_id, document_id, chunk_index)
);

-- Vector search index. HNSW is global rather than per-tenant, so a tenant-scoped query is an
-- approximate search followed by an RLS filter; fine at this scale. Revisit with partitioning or
-- per-tenant partial indexes if a single tenant ever owns a large share of the vectors.
CREATE INDEX chunks_embedding_hnsw_idx ON chunks USING hnsw (embedding vector_cosine_ops);

ALTER TABLE chunks ENABLE ROW LEVEL SECURITY;
-- Without FORCE, the table owner would silently bypass every policy below.
ALTER TABLE chunks FORCE ROW LEVEL SECURITY;

CREATE POLICY chunks_select ON chunks
    FOR SELECT
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY chunks_insert ON chunks
    FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY chunks_update ON chunks
    FOR UPDATE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY chunks_delete ON chunks
    FOR DELETE
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
