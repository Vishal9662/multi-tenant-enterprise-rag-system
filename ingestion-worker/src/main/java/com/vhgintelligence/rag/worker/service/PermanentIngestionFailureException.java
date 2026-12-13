package com.vhgintelligence.rag.worker.service;

public final class PermanentIngestionFailureException extends IngestionFailureException {

    public PermanentIngestionFailureException(IngestionFailureCode code, String message) {
        super(code, message);
    }

    public PermanentIngestionFailureException(IngestionFailureCode code, String message, Throwable cause) {
        super(code, message, cause);
    }
}
