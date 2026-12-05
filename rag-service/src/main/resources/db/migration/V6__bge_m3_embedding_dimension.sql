-- BAAI/bge-m3 dense vectors have 1024 dimensions. Fail rather than silently truncate vectors
-- created with the previous model; those rows must be re-embedded before this migration.
CREATE POLICY chunks_migration_inspect ON chunks FOR SELECT
    USING (current_user = pg_get_userbyid(
        (SELECT relowner FROM pg_class WHERE oid = 'public.chunks'::regclass)));

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM chunks WHERE embedding IS NOT NULL) THEN
        RAISE EXCEPTION 'Cannot switch chunks.embedding to BGE-M3: non-null vectors must be re-embedded first';
    END IF;
END
$$;

DROP POLICY chunks_migration_inspect ON chunks;
DROP INDEX chunks_embedding_hnsw_idx;
ALTER TABLE chunks ALTER COLUMN embedding TYPE vector(1024)
    USING NULL::vector(1024);
CREATE INDEX chunks_embedding_hnsw_idx
    ON chunks USING hnsw (embedding vector_cosine_ops);
