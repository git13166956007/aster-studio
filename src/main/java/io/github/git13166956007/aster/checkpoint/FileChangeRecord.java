package io.github.git13166956007.aster.checkpoint;

import java.time.Instant;

/** Snapshot of a single workspace file change recorded during an agent run. */
public record FileChangeRecord(
        String runId,
        String workspaceId,
        String relativePath,
        boolean existedBefore,
        String beforeContent,
        String afterContent,
        Instant recordedAt) {

    public FileChangeRecord {
        if (recordedAt == null) recordedAt = Instant.now();
    }
}
