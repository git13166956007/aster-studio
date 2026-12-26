package io.github.git13166956007.aster.hook;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryHookStore implements HookStore {
    private final Map<String, Map<String, HookRule>> byTenant = new ConcurrentHashMap<>();

    @Override
    public void save(String tenantId, HookRule rule) {
        byTenant.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>()).put(rule.id(), rule);
    }

    @Override
    public Optional<HookRule> find(String tenantId, String id) {
        Map<String, HookRule> map = byTenant.get(tenantId);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(id));
    }

    @Override
    public List<HookRule> list(String tenantId) {
        Map<String, HookRule> map = byTenant.get(tenantId);
        if (map == null) return List.of();
        return map.values().stream()
                .sorted(Comparator.comparing(HookRule::createdAt).reversed())
                .toList();
    }

    @Override
    public boolean delete(String tenantId, String id) {
        Map<String, HookRule> map = byTenant.get(tenantId);
        return map != null && map.remove(id) != null;
    }
}
