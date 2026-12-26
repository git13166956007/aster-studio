package io.github.git13166956007.aster.quota;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryScopedQuotaStore implements ScopedQuotaStore {
    private final Map<String, ScopedQuota> items = new ConcurrentHashMap<>();

    @Override
    public ScopedQuota find(String tenantId, String scopeType, String scopeId) {
        return items.get(key(tenantId, scopeType, scopeId));
    }

    @Override
    public void save(ScopedQuota quota) {
        items.put(key(quota.tenantId(), quota.scopeType(), quota.scopeId()), quota);
    }

    @Override
    public List<ScopedQuota> listByScope(String tenantId, String scopeType) {
        String normalizedScope = ScopedQuota.normalizeScopeType(scopeType);
        return items.values().stream()
                .filter(q -> tenantId.equals(q.tenantId()) && normalizedScope.equals(q.scopeType()))
                .sorted(Comparator.comparing(ScopedQuota::scopeId))
                .toList();
    }

    private static String key(String tenantId, String scopeType, String scopeId) {
        return tenantId + "\u0000" + ScopedQuota.normalizeScopeType(scopeType) + "\u0000" + scopeId;
    }
}
