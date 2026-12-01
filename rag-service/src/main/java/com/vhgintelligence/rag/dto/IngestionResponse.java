package com.vhgintelligence.rag.dto;

import java.util.UUID;

public record IngestionResponse(UUID documentId, String filename, long sizeBytes, String status) {
}
