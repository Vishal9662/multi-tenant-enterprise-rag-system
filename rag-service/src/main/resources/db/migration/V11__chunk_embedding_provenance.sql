-- Preserve the ingestion generation and embedding configuration that produced each chunk.
ALTER TABLE chunks
    ADD COLUMN processing_generation BIGINT,
    ADD COLUMN embedding_provider TEXT,
    ADD COLUMN embedding_model TEXT,
    ADD COLUMN embedding_version TEXT,
    ADD COLUMN embedding_dimension INTEGER;

ALTER TABLE chunks
    ADD CONSTRAINT chunks_embedding_provenance_check
    CHECK (
        (processing_generation IS NULL AND embedding_provider IS NULL AND embedding_model IS NULL
            AND embedding_version IS NULL AND embedding_dimension IS NULL)
        OR
        (processing_generation IS NOT NULL AND embedding_provider IS NOT NULL
            AND embedding_model IS NOT NULL AND embedding_version IS NOT NULL
            AND embedding_dimension IS NOT NULL
            AND processing_generation >= 0 AND length(embedding_provider) > 0
            AND length(embedding_model) > 0 AND length(embedding_version) > 0
            AND embedding_dimension > 0)
    ),
    ADD CONSTRAINT chunks_embedding_dimension_matches_vector_check
        CHECK (embedding IS NULL OR embedding_dimension IS NULL
            OR embedding_dimension = vector_dims(embedding));
