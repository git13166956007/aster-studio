package io.github.git13166956007.aster.hook;

import java.util.List;
import java.util.Optional;

public interface HookStore {
    void save(String tenantId, HookRule rule);

    Optional<HookRule> find(String tenantId, String id);

    List<HookRule> list(String tenantId);

    boolean delete(String tenantId, String id);
}
