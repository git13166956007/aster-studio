package io.github.git13166956007.aster.quota;

public interface TenantQuotaStore {
    TenantQuota find(String tenantId);

    void save(TenantQuota quota);
}
