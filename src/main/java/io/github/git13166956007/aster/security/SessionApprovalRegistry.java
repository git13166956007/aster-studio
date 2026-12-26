package io.github.git13166956007.aster.security;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Tracks per-session ("本会话允许") tool approvals scoped by tenant and conversation ID. */
public final class SessionApprovalRegistry {
    private final Set<String> granted = ConcurrentHashMap.newKeySet();
    private volatile SessionApprovalStore store;

    public SessionApprovalRegistry() {}

    public SessionApprovalRegistry(SessionApprovalStore store) {
        this.store = store;
    }

    public void setStore(SessionApprovalStore store) {
        this.store = store;
    }

    public void grant(String tenantId, String conversationId, String toolName) {
        if (conversationId == null || conversationId.isBlank() || toolName == null || toolName.isBlank()) return;
        granted.add(key(tenantId, conversationId, toolName));
        SessionApprovalStore backing = this.store;
        if (backing != null) {
            backing.grant(tenantId, conversationId, toolName);
        }
    }

    public boolean isGranted(String tenantId, String conversationId, String toolName) {
        if (conversationId == null || conversationId.isBlank() || toolName == null || toolName.isBlank()) return false;
        if (granted.contains(key(tenantId, conversationId, toolName))) return true;
        SessionApprovalStore backing = this.store;
        if (backing != null && backing.isGranted(tenantId, conversationId, toolName)) {
            granted.add(key(tenantId, conversationId, toolName));
            return true;
        }
        return false;
    }

    public void clearConversation(String tenantId, String conversationId) {
        if (conversationId == null || conversationId.isBlank()) return;
        String prefix = (tenantId == null ? "default" : tenantId) + "\u0000" + conversationId + "\u0000";
        granted.removeIf(entry -> entry.startsWith(prefix));
        SessionApprovalStore backing = this.store;
        if (backing != null) {
            backing.clearConversation(tenantId, conversationId);
        }
    }

    private static String key(String tenantId, String conversationId, String toolName) {
        return (tenantId == null || tenantId.isBlank() ? "default" : tenantId)
                + "\u0000" + conversationId + "\u0000" + toolName;
    }
}
