package io.github.git13166956007.aster.quota;

import java.util.List;

public interface ScopedQuotaStore {
    ScopedQuota find(String tenantId, String scopeType, String scopeId);

    void save(ScopedQuota quota);

    List<ScopedQuota> listByScope(String tenantId, String scopeType);
}
