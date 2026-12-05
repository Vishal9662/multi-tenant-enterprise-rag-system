package com.vhgintelligence.rag.persistence;

/** Persisted lifecycle states for a document's original file and derived chunks. */
public enum DocumentStatus {
    PENDING,
    UPLOADING,
    STORED,
    PROCESSING,
    READY,
    FAILED,
    DELETE_PENDING,
    DELETED
}
