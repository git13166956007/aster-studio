package io.github.git13166956007.aster.skill;

import java.util.LinkedHashMap;
import java.util.Map;

public final class InMemorySkillStateStore implements SkillStateStore {
    private final Map<String, Map<String, Boolean>> states = new LinkedHashMap<>();

    @Override
    public synchronized Map<String, Boolean> list() {
        return new LinkedHashMap<>(states.getOrDefault(
                io.github.git13166956007.aster.security.TenantContext.get(), Map.of()));
    }

    @Override
    public synchronized void save(String skillId, boolean enabled) {
        states.computeIfAbsent(io.github.git13166956007.aster.security.TenantContext.get(), ignored -> new LinkedHashMap<>())
                .put(skillId, enabled);
    }

    @Override
    public synchronized void delete(String skillId) {
        Map<String, Boolean> tenant = states.get(io.github.git13166956007.aster.security.TenantContext.get());
        if (tenant != null) tenant.remove(skillId);
    }
}
