package com.vhgintelligence.rag.worker.listener;

/** Invalid event payloads are permanent failures and must not consume transient retries. */
public class InvalidIngestionEventException extends RuntimeException {

    public InvalidIngestionEventException(String message) {
        super(message);
    }

    public InvalidIngestionEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
