package io.github.git13166956007.aster.memory;

import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;

/** Emits audit records for human and agent changes to workspace MEMORY.md. */
public final class WorkspaceMemoryAudit {
    private final AuditLogger audit;

    public WorkspaceMemoryAudit(AuditLogger audit) {
        this.audit = audit;
    }

    public void changed(String workspaceId, String operation, boolean allowed, String detail) {
        if (audit == null) return;
        if (allowed) audit.logAllowed(SecurityContext.get(), "MEMORY_" + operation, "workspace_memory",
                workspaceId, detail);
        else audit.logDenied(SecurityContext.get(), "MEMORY_" + operation, "workspace_memory",
                workspaceId, detail);
    }
}
