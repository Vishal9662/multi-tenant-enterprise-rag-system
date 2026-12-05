package com.vhgintelligence.rag.dto;

import java.util.List;
import java.util.UUID;

public record ChatResponse(String answer, List<Source> sources) {
    public record Source(UUID documentId, String filename, int chunkIndex,
                         String excerpt, double relevance) {
    }
}
