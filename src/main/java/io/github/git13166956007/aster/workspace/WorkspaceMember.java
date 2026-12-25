package io.github.git13166956007.aster.workspace;

import java.util.Locale;
import java.util.Set;

/** Membership of a user in a workspace. */
public record WorkspaceMember(String workspaceId, String userId, String role) {
    public static final Set<String> ROLES = Set.of("owner", "admin", "member", "viewer", "legacy");

    public WorkspaceMember {
        if (workspaceId == null || workspaceId.isBlank()) throw new IllegalArgumentException("workspaceId must not be blank");
        if (userId == null || userId.isBlank()) throw new IllegalArgumentException("userId must not be blank");
        role = role == null ? "member" : role.trim().toLowerCase(Locale.ROOT);
        if (!ROLES.contains(role)) throw new IllegalArgumentException("invalid workspace role: " + role);
    }

    public boolean canWrite() {
        return !"viewer".equals(role);
    }

    public boolean canManage() {
        return "owner".equals(role) || "admin".equals(role);
    }
}
