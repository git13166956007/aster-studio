package io.github.git13166956007.aster.security;

import java.time.Instant;
import java.util.Set;

/** Non-sensitive metadata for a persisted or in-memory API key. */
public record ApiKeyInfo(
        String keyHash,
        String keyPreview,
        String userId,
        String tenantId,
        Set<String> roles,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt) {
}
