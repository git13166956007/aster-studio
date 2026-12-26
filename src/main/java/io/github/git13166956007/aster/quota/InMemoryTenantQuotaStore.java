package io.github.git13166956007.aster.quota;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryTenantQuotaStore implements TenantQuotaStore {
    private final Map<String, TenantQuota> quotas = new ConcurrentHashMap<>();

    @Override
    public TenantQuota find(String tenantId) {
        return quotas.get(tenantId);
    }

    @Override
    public void save(TenantQuota quota) {
        quotas.put(quota.tenantId(), quota);
    }
}
