package com.vhgintelligence.rag.worker.service;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DocumentChunker {

    private final int chunkSize;
    private final int overlap;

    public DocumentChunker(@Value("${vhg.ingestion.chunk-size-characters:2500}") int chunkSize,
                           @Value("${vhg.ingestion.chunk-overlap-characters:250}") int overlap) {
        if (chunkSize < 1 || overlap < 0 || overlap >= chunkSize) {
            throw new IllegalArgumentException("Chunk size must be positive and overlap smaller than the chunk size");
        }
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    public List<String> split(String source) {
        return split(source, Integer.MAX_VALUE);
    }

    public List<String> split(String source, int maxChunks) {
        if (maxChunks < 1) {
            throw new IllegalArgumentException("Maximum chunk count must be positive");
        }
        String text = source == null ? "" : source.replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) {
            return List.of();
        }

        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());
            if (end < text.length()) {
                int boundary = text.lastIndexOf(' ', end);
                if (boundary > start + (chunkSize / 2)) {
                    end = boundary;
                }
            }
            String chunk = text.substring(start, end).trim();
            if (!chunk.isEmpty()) {
                if (chunks.size() >= maxChunks) {
                    throw new PermanentIngestionFailureException(
                            IngestionFailureCode.EXTRACTION_LIMIT_EXCEEDED,
                            "Document exceeds the configured chunk count limit");
                }
                chunks.add(chunk);
            }
            if (end == text.length()) {
                break;
            }
            start = Math.max(start + 1, end - overlap);
        }
        return List.copyOf(chunks);
    }
}
