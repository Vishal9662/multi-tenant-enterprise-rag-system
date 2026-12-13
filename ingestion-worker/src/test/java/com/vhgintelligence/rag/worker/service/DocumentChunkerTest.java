package com.vhgintelligence.rag.worker.service;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class DocumentChunkerTest {

    @Test
    void stopsWhenConfiguredChunkCountIsExceeded() {
        DocumentChunker chunker = new DocumentChunker(4, 0);

        assertThrows(PermanentIngestionFailureException.class,
                () -> chunker.split("one two three four five six", 1));
    }
}
