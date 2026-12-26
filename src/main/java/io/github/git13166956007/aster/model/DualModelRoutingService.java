package io.github.git13166956007.aster.model;

import io.github.git13166956007.aster.agent.AgentMode;
import io.github.git13166956007.aster.security.TenantContext;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Resolves preferred model IDs by AgentMode (Plan vs Execute) when no explicit model is requested. */
public final class DualModelRoutingService {
    private final Map<String, DualModelRoutingConfig> byTenant = new ConcurrentHashMap<>();
    private final DualModelRoutingConfig defaultConfig;

    public DualModelRoutingService(DualModelRoutingConfig defaultConfig) {
        this.defaultConfig = defaultConfig == null ? DualModelRoutingConfig.disabled() : defaultConfig;
    }

    public DualModelRoutingConfig get() {
        return byTenant.getOrDefault(TenantContext.get(), defaultConfig);
    }

    public DualModelRoutingConfig update(DualModelRoutingConfig next) {
        DualModelRoutingConfig normalized = new DualModelRoutingConfig(
                blankToNull(next.planningModelId()),
                blankToNull(next.executionModelId()),
                next.escalateToPlanningOnFailure());
        byTenant.put(TenantContext.get(), normalized);
        return normalized;
    }

    public String resolveModelId(AgentMode mode, String explicitModelId) {
        if (explicitModelId != null && !explicitModelId.isBlank()) return explicitModelId;
        DualModelRoutingConfig cfg = get();
        if (mode == AgentMode.PLANNING && cfg.planningModelId() != null) {
            return cfg.planningModelId();
        }
        if (mode == AgentMode.EXECUTION && cfg.executionModelId() != null) {
            return cfg.executionModelId();
        }
        return explicitModelId;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
