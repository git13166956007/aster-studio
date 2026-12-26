package io.github.git13166956007.aster.security;

import java.util.Set;

/** Authenticated caller identity carried through the request lifecycle. */
public record Principal(String userId, String tenantId, Set<String> roles) {
    public Principal {
        if (userId == null || userId.isBlank()) throw new IllegalArgumentException("userId must not be blank");
        if (tenantId == null || tenantId.isBlank()) tenantId = "default";
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean isSuperAdmin() {
        return roles.contains("super_admin");
    }

    public boolean isAdmin() {
        return roles.contains("admin") || roles.contains("tenant_admin") || roles.contains("super_admin");
    }

    public boolean isWorkspaceAdmin() {
        return isAdmin() || roles.contains("workspace_admin");
    }

    public boolean isAuditor() {
        return isAdmin() || roles.contains("auditor");
    }
}
