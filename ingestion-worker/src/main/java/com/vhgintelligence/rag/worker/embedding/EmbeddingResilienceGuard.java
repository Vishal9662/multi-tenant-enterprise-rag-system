package com.vhgintelligence.rag.worker.embedding;

import com.vhgintelligence.rag.worker.service.IngestionFailureCode;
import com.vhgintelligence.rag.worker.service.IngestionFailureException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Process-local concurrency/rate limits and a circuit breaker for hosted embedding calls. */
final class EmbeddingResilienceGuard {

    private final Semaphore requests;
    private final long requestTimeoutMillis;
    private final long minimumRequestIntervalNanos;
    private final int failureThreshold;
    private final long openMillis;

    private long nextRequestNanos;
    private int consecutiveFailures;
    private long openUntilNanos;
    private boolean halfOpenProbe;

    EmbeddingResilienceGuard(int maxConcurrentRequests, double maxRequestsPerSecond,
                             int failureThreshold, long openMillis, long requestTimeoutMillis) {
        this.requests = new Semaphore(maxConcurrentRequests, true);
        this.minimumRequestIntervalNanos = (long) (1_000_000_000d / maxRequestsPerSecond);
        this.failureThreshold = failureThreshold;
        this.openMillis = openMillis;
        this.requestTimeoutMillis = requestTimeoutMillis;
    }

    synchronized void beforeOperation() {
        long now = System.nanoTime();
        if (openUntilNanos == 0) {
            return;
        }
        if (now < openUntilNanos || halfOpenProbe) {
            throw new IngestionFailureException(IngestionFailureCode.EMBEDDING_PROVIDER_ERROR,
                    "Embedding circuit breaker is open");
        }
        halfOpenProbe = true;
    }

    void acquireRequestSlot() {
        boolean acquired = false;
        try {
            if (!requests.tryAcquire(requestTimeoutMillis, TimeUnit.MILLISECONDS)) {
                throw new IngestionFailureException(IngestionFailureCode.EMBEDDING_TIMEOUT,
                        "Timed out waiting for an embedding request slot");
            }
            acquired = true;
            reserveRatePermit();
        } catch (InterruptedException ex) {
            if (acquired) {
                requests.release();
            }
            Thread.currentThread().interrupt();
            throw new IngestionFailureException(IngestionFailureCode.EMBEDDING_TIMEOUT,
                    "Interrupted while waiting for an embedding request slot", ex);
        } catch (RuntimeException ex) {
            if (acquired) {
                requests.release();
            }
            throw ex;
        }
    }

    void releaseRequestSlot() {
        requests.release();
    }

    private void reserveRatePermit() throws InterruptedException {
        while (true) {
            long waitNanos;
            synchronized (this) {
                long now = System.nanoTime();
                waitNanos = Math.max(0, nextRequestNanos - now);
                if (waitNanos == 0) {
                    nextRequestNanos = now + minimumRequestIntervalNanos;
                    return;
                }
            }
            TimeUnit.NANOSECONDS.sleep(waitNanos);
        }
    }

    synchronized void operationSucceeded() {
        consecutiveFailures = 0;
        openUntilNanos = 0;
        halfOpenProbe = false;
    }

    synchronized void operationFailed() {
        halfOpenProbe = false;
        if (openUntilNanos != 0 || ++consecutiveFailures >= failureThreshold) {
            openUntilNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(openMillis);
        }
    }
}
