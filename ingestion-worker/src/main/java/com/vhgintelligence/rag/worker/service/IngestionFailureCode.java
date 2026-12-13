package com.vhgintelligence.rag.worker.service;

/** Stable failure codes persisted on documents; exception text and document content are excluded. */
public enum IngestionFailureCode {
    DOCUMENT_NOT_READABLE,
    UNSUPPORTED_FORMAT,
    EXTRACTION_LIMIT_EXCEEDED,
    EMBEDDING_TIMEOUT,
    EMBEDDING_PROVIDER_ERROR,
    INVALID_EMBEDDING_RESPONSE,
    CHUNK_PERSISTENCE_FAILED,
    INGESTION_FAILURE
}
