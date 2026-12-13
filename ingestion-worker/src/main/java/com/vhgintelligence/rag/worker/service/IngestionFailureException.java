package com.vhgintelligence.rag.worker.service;

public class IngestionFailureException extends RuntimeException {

    private final IngestionFailureCode code;

    public IngestionFailureException(IngestionFailureCode code, String message) {
        super(message);
        this.code = code;
    }

    public IngestionFailureException(IngestionFailureCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public IngestionFailureCode code() {
        return code;
    }
}
