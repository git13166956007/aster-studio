package io.github.git13166956007.aster.security;

/** Backing store for per-session tool approvals so multiple replicas can share grants. */
public interface SessionApprovalStore {
    void grant(String tenantId, String conversationId, String toolName);

    boolean isGranted(String tenantId, String conversationId, String toolName);

    void clearConversation(String tenantId, String conversationId);
}
