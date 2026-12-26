package io.github.git13166956007.aster.security;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryDlpPolicyStore implements DlpPolicyStore {
    private final Map<String, DlpPolicy> policies = new ConcurrentHashMap<>();

    @Override
    public DlpPolicy find(String tenantId) {
        return policies.get(tenantId == null || tenantId.isBlank() ? "default" : tenantId);
    }

    @Override
    public void save(DlpPolicy policy) {
        policies.put(policy.tenantId(), policy);
    }
}
