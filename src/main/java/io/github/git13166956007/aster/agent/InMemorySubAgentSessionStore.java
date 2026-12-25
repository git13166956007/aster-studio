package io.github.git13166956007.aster.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import io.github.git13166956007.aster.security.TenantContext;

public final class InMemorySubAgentSessionStore implements SubAgentSessionStore {
    private final Map<String, SubAgentSessionData> sessions = new ConcurrentHashMap<String, SubAgentSessionData>();

    @Override
    public List<SubAgentSessionData> list() {
        return sessions.values().stream()
                .filter(session -> TenantContext.get().equals(session.tenantId()))
                .sorted(Comparator.comparing(SubAgentSessionData::createdAt).reversed())
                .toList();
    }

    @Override
    public SubAgentSessionData find(String id) {
        SubAgentSessionData session = sessions.get(id);
        return session != null && TenantContext.get().equals(session.tenantId()) ? session : null;
    }

    @Override
    public void save(SubAgentSessionData session) {
        sessions.put(session.id(), session);
    }

    @Override
    public void delete(String id) {
        sessions.remove(id);
    }
}
