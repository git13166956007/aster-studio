package io.github.git13166956007.aster.hook;

import java.time.Instant;
import java.util.UUID;

public record HookRule(
        String id,
        String name,
        HookEvent event,
        String toolPattern,
        String argumentPattern,
        HookAction action,
        String targetUrl,
        String message,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt) {

    public HookRule {
        if (id == null || id.isBlank()) id = UUID.randomUUID().toString();
        if (name == null || name.isBlank()) throw new IllegalArgumentException("hook name is required");
        if (event == null) throw new IllegalArgumentException("hook event is required");
        if (toolPattern == null || toolPattern.isBlank()) toolPattern = "*";
        if (action == null) throw new IllegalArgumentException("hook action is required");
        createdAt = createdAt == null ? Instant.now() : createdAt;
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
    }
}
