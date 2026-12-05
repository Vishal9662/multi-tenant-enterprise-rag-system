package com.vhgintelligence.rag.worker.embedding;

import java.util.List;
import java.util.UUID;

/**
 * Provider-neutral boundary for embedding generation. Implementations must return one
 * vector per input text, in the same order, using the configured dimensions.
 */
public interface EmbeddingClient {

    List<List<Double>> embed(List<String> texts, UUID tenantId, UUID documentId);
}
