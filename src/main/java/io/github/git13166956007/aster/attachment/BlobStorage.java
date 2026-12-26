package io.github.git13166956007.aster.attachment;

import java.io.IOException;

/** Minimal object storage abstraction for tenant-scoped attachment binaries and metadata. */
public interface BlobStorage {
    void put(String key, byte[] bytes, String contentType) throws IOException;

    byte[] get(String key) throws IOException;

    boolean exists(String key) throws IOException;

    void delete(String key) throws IOException;
}
