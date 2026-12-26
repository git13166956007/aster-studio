package io.github.git13166956007.aster.schedule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryScheduledJobStore implements ScheduledJobStore {
    private final Map<String, Map<String, ScheduledJob>> byTenant = new ConcurrentHashMap<>();

    @Override
    public void save(ScheduledJob job) {
        byTenant.computeIfAbsent(job.tenantId(), k -> new ConcurrentHashMap<>()).put(job.id(), job);
    }

    @Override
    public Optional<ScheduledJob> find(String tenantId, String id) {
        Map<String, ScheduledJob> map = byTenant.get(tenantId);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(id));
    }

    @Override
    public List<ScheduledJob> list(String tenantId) {
        Map<String, ScheduledJob> map = byTenant.get(tenantId);
        if (map == null) return List.of();
        return map.values().stream()
                .sorted(Comparator.comparing(ScheduledJob::createdAt).reversed())
                .toList();
    }

    @Override
    public List<ScheduledJob> listAll() {
        List<ScheduledJob> all = new ArrayList<>();
        byTenant.values().forEach(m -> all.addAll(m.values()));
        return List.copyOf(all);
    }

    @Override
    public boolean delete(String tenantId, String id) {
        Map<String, ScheduledJob> map = byTenant.get(tenantId);
        return map != null && map.remove(id) != null;
    }
}
