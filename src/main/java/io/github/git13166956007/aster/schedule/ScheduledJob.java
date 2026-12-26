package io.github.git13166956007.aster.schedule;

import java.time.Instant;
import java.util.UUID;

public record ScheduledJob(
        String id,
        String tenantId,
        String name,
        String prompt,
        String cronExpression,
        String agentId,
        String modelId,
        String mode,
        boolean enabled,
        Instant lastRunAt,
        String lastRunId,
        String lastStatus,
        Instant createdAt,
        Instant updatedAt) {

    public ScheduledJob {
        if (id == null || id.isBlank()) id = UUID.randomUUID().toString();
        if (tenantId == null || tenantId.isBlank()) tenantId = "default";
        if (name == null || name.isBlank()) throw new IllegalArgumentException("job name is required");
        if (prompt == null || prompt.isBlank()) throw new IllegalArgumentException("job prompt is required");
        if (cronExpression == null || cronExpression.isBlank()) throw new IllegalArgumentException("cronExpression is required");
        if (mode == null || mode.isBlank()) mode = "chat";
        createdAt = createdAt == null ? Instant.now() : createdAt;
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
    }
}
