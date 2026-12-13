package com.vhgintelligence.rag.worker.embedding;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.vhgintelligence.rag.worker.service.IngestionFailureException;
import org.junit.jupiter.api.Test;

class EmbeddingResilienceGuardTest {

    @Test
    void opensCircuitAfterThresholdAndAllowsProbeAfterCooldown() throws InterruptedException {
        EmbeddingResilienceGuard guard = new EmbeddingResilienceGuard(1, 1000, 1, 100, 100);
        guard.beforeOperation();
        guard.operationFailed();

        assertThrows(IngestionFailureException.class, guard::beforeOperation);
        Thread.sleep(110);
        assertDoesNotThrow(guard::beforeOperation);
        guard.operationSucceeded();
        assertDoesNotThrow(guard::beforeOperation);
    }
}
