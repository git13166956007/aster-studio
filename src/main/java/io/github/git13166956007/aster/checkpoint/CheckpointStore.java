package io.github.git13166956007.aster.checkpoint;

import java.util.List;

public interface CheckpointStore {
    void save(String tenantId, FileChangeRecord record);

    List<FileChangeRecord> listByRun(String tenantId, String runId);
}
