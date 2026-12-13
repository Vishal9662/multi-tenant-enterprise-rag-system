package com.vhgintelligence.rag.worker.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChunkRepositoryTest {

    @Test
    void chunkIdentityIsDeterministicAndTenantScoped() {
        UUID tenantId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();

        UUID first = ChunkRepository.deterministicChunkId(tenantId, documentId, 4);

        assertEquals(first, ChunkRepository.deterministicChunkId(tenantId, documentId, 4));
        assertNotEquals(first, ChunkRepository.deterministicChunkId(tenantId, documentId, 5));
        assertNotEquals(first, ChunkRepository.deterministicChunkId(UUID.randomUUID(), documentId, 4));
    }
}
