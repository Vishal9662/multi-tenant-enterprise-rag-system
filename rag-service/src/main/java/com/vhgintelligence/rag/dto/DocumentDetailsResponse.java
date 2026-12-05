package com.vhgintelligence.rag.dto;

import java.util.UUID;

public record DocumentDetailsResponse(UUID documentId,
                                      String filename,
                                      String contentType,
                                      long sizeBytes,
                                      String status,
                                      String failureReason) {
}
