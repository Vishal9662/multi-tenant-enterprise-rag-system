package com.vhgintelligence.rag.storage;

import java.io.InputStream;

/** Private object storage operations used for original tenant documents. */
public interface DocumentObjectStore {

    void put(String objectKey, InputStream content, long contentLength, String contentType);

    InputStream get(String objectKey);

    void delete(String objectKey);
}
