package io.github.git13166956007.aster.checkpoint;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class InMemoryCheckpointStore implements CheckpointStore {
    private final Map<String, CopyOnWriteArrayList<FileChangeRecord>> byRun = new ConcurrentHashMap<>();

    @Override
    public void save(String tenantId, FileChangeRecord record) {
        byRun.computeIfAbsent(key(tenantId, record.runId()), k -> new CopyOnWriteArrayList<>()).add(record);
    }

    @Override
    public List<FileChangeRecord> listByRun(String tenantId, String runId) {
        List<FileChangeRecord> list = byRun.get(key(tenantId, runId));
        return list == null ? List.of() : List.copyOf(list);
    }

    private static String key(String tenantId, String runId) {
        return (tenantId == null ? "default" : tenantId) + "\u0000" + runId;
    }
}
