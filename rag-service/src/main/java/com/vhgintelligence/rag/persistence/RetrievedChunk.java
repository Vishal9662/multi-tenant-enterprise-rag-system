package com.vhgintelligence.rag.persistence;

import java.util.UUID;

public record RetrievedChunk(UUID documentId, String filename, int chunkIndex,
                             String content, double relevance) {
}
