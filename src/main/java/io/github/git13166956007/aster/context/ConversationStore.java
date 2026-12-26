package io.github.git13166956007.aster.context;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.session.event.SessionEventLog;
import java.util.List;

public interface ConversationStore {
    /** Tenant-scoped access binding and immutable lifecycle generation for source scans. */
    record SourceIdentity(String workspaceId, String generation, String ownerUserId, String visibility) {
        public SourceIdentity(String workspaceId, String generation) {
            this(workspaceId, generation, null, ConversationInfo.VISIBILITY_WORKSPACE);
        }

        public SourceIdentity {
            visibility = ConversationInfo.normalizeVisibility(visibility);
        }
    }
    record ForkedAtMessage(String conversationId, ChatMessage question) { }
    record RetryBranch(String conversationId, String questionEventId, ChatMessage question) { }
    record RetryVersion(String conversationId, String questionEventId) { }
    default SessionEventLog eventLog() {
        return null;
    }

    String open(String conversationId, String title) throws Exception;

    default String open(String conversationId, String title, String workspaceId) throws Exception {
        return open(conversationId, title);
    }

    default String open(String conversationId, String title, String workspaceId,
                        String ownerUserId, String visibility) throws Exception {
        return open(conversationId, title, workspaceId);
    }

    default void updateVisibility(String conversationId, String visibility) throws Exception {
        throw new UnsupportedOperationException("conversation visibility update is not supported");
    }

    default String workspaceId(String conversationId) throws Exception {
        return null;
    }

    default void bindWorkspace(String conversationId, String workspaceId) throws Exception {
        throw new UnsupportedOperationException("conversation workspace binding is not supported");
    }

    default List<ConversationInfo> list(int limit) throws Exception {
        throw new UnsupportedOperationException("conversation listing is not supported");
    }

    default void rename(String conversationId, String title) throws Exception {
        throw new UnsupportedOperationException("conversation renaming is not supported");
    }

    default boolean delete(String conversationId) throws Exception {
        throw new UnsupportedOperationException("conversation deletion is not supported");
    }

    default List<ConversationSearchResult> search(String query, int limit) throws Exception {
        throw new UnsupportedOperationException("conversation search is not supported");
    }

    List<ChatMessage> load(String conversationId, int limit) throws Exception;

    void append(String conversationId, ChatMessage message) throws Exception;

    /** Appends a message with a caller-owned idempotency key when the transport has one. */
    default void append(String conversationId, String eventId, ChatMessage message) throws Exception {
        append(conversationId, message);
    }

    default boolean exists(String conversationId) throws Exception {
        return !load(conversationId, 1).isEmpty();
    }

    /** Checks the tenant-scoped conversation record and lifecycle for source access. */
    default boolean sourceExists(String conversationId) throws Exception {
        return exists(conversationId);
    }

    /** Implementations should read workspace and generation from the same consistent snapshot. */
    default SourceIdentity sourceIdentity(String conversationId) throws Exception {
        throw new UnsupportedOperationException("stable source identity is required for source scans");
    }

    default List<ChatMessage> replay(String conversationId) throws Exception {
        return load(conversationId, Integer.MAX_VALUE);
    }

    default String fork(String conversationId, String title) throws Exception {
        throw new UnsupportedOperationException("atomic conversation fork is not supported");
    }

    /** Atomically revalidates the authorized lifecycle and creates the entire fork. */
    default String fork(String conversationId, String title, SourceIdentity expected) throws Exception {
        throw new UnsupportedOperationException("atomic conversation fork is not supported");
    }

    /** Atomically copies only events preceding the specified user message and returns that message. */
    default ForkedAtMessage forkBeforeUserMessage(String conversationId, String title, String eventId,
                                                  SourceIdentity expected) throws Exception {
        throw new UnsupportedOperationException("atomic message-anchored fork is not supported");
    }

    /** Creates a durable retry branch, including its original question and version association. */
    default RetryBranch createRetryBranch(String conversationId, String title, String eventId,
                                          SourceIdentity expected) throws Exception {
        return createRetryBranch(conversationId, title, eventId, expected, java.util.UUID.randomUUID().toString());
    }

    /** targetId is caller-scoped and stable across transport retries. */
    default RetryBranch createRetryBranch(String conversationId, String title, String eventId,
                                          SourceIdentity expected, String targetId) throws Exception {
        return createRetryBranch(conversationId, title, eventId, expected, targetId, java.util.UUID.randomUUID().toString());
    }

    default RetryBranch createRetryBranch(String conversationId, String title, String eventId,
                                          SourceIdentity expected, String targetId, String targetQuestionEventId) throws Exception {
        throw new UnsupportedOperationException("retry branches are not supported");
    }

    default List<RetryVersion> retryVersions(String conversationId, String eventId) throws Exception {
        throw new UnsupportedOperationException("retry branches are not supported");
    }

    default ConversationSummary loadSummary(String conversationId) throws Exception {
        return null;
    }

    default void saveSummary(String conversationId, ConversationSummary summary) throws Exception {
        throw new UnsupportedOperationException("conversation summaries are not supported");
    }

    /** Persists a summary only when it advances the covered message count. */
    default boolean saveSummaryIfNewer(String conversationId, ConversationSummary summary) throws Exception {
        ConversationSummary current = loadSummary(conversationId);
        if (current != null && current.coveredMessageCount() >= summary.coveredMessageCount()) return false;
        saveSummary(conversationId, summary);
        return true;
    }

    /** Atomically validates the lifecycle used for a compaction before publishing its summary. */
    default boolean saveSummaryIfNewer(String conversationId, ConversationSummary summary,
                                       SourceIdentity expected) throws Exception {
        throw new UnsupportedOperationException("atomic source identity validation is required for compaction");
    }
}
