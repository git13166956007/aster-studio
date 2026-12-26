package io.github.git13166956007.aster.attachment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class LocalBlobStorage implements BlobStorage {
    private final Path root;

    public LocalBlobStorage(Path root) {
        this.root = root.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.root);
        } catch (IOException e) {
            throw new IllegalStateException("cannot create upload directory", e);
        }
    }

    @Override
    public void put(String key, byte[] bytes, String contentType) throws IOException {
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Files.write(target, bytes);
    }

    @Override
    public byte[] get(String key) throws IOException {
        Path target = resolve(key);
        if (!Files.isRegularFile(target)) {
            throw new IllegalArgumentException("附件不存在或不可访问");
        }
        return Files.readAllBytes(target);
    }

    @Override
    public boolean exists(String key) {
        return Files.isRegularFile(resolve(key));
    }

    @Override
    public void delete(String key) throws IOException {
        Files.deleteIfExists(resolve(key));
    }

    private Path resolve(String key) {
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("invalid storage key");
        }
        return resolved;
    }
}
