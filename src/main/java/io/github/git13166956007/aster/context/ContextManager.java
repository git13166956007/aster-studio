package io.github.git13166956007.aster.context;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.model.ModelTokenizer;
import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ContextManager {
    private final ConversationStore store;
    private final int maxHistoryMessages;
    private final int maxContextTokens;
    private final int maxProviderTokens;
    private final WorkspaceRegistry workspaces;
    private final Map<String, ContextProvider> providers = new ConcurrentHashMap<String, ContextProvider>();
    private volatile io.github.git13166956007.aster.hook.HookEngine hookEngine;

    public void setHookEngine(io.github.git13166956007.aster.hook.HookEngine hookEngine) {
        this.hookEngine = hookEngine;
    }

    public ContextManager(ConversationStore store, int maxHistoryMessages) {
        this(store, maxHistoryMessages, 12000);
    }

    public ContextManager(ConversationStore store, int maxHistoryMessages, int maxContextTokens) {
        this(store, maxHistoryMessages, maxContextTokens, Math.min(maxContextTokens, 4000));
    }

    public ContextManager(ConversationStore store, int maxHistoryMessages, int maxContextTokens, int maxProviderTokens) {
        this(store, maxHistoryMessages, maxContextTokens, maxProviderTokens, null);
    }

    public ContextManager(ConversationStore store, int maxHistoryMessages, int maxContextTokens,
                          int maxProviderTokens, WorkspaceRegistry workspaces) {
        if (maxHistoryMessages < 1) throw new IllegalArgumentException("maxHistoryMessages must be positive");
        if (maxContextTokens < 1) throw new IllegalArgumentException("maxContextTokens must be positive");
        if (maxProviderTokens < 1) throw new IllegalArgumentException("maxProviderTokens must be positive");
        this.store = store;
        this.maxHistoryMessages = maxHistoryMessages;
        this.maxContextTokens = maxContextTokens;
        this.maxProviderTokens = Math.min(maxContextTokens, maxProviderTokens);
        this.workspaces = workspaces;
    }

    public AutoCloseable registerProvider(ContextProvider provider) {
        if (provider == null || provider.id() == null || provider.id().isBlank()) {
            throw new IllegalArgumentException("context provider id must not be blank");
        }
        String id = provider.id().trim().toLowerCase(java.util.Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,64}")) throw new IllegalArgumentException("invalid context provider id");
        ContextProvider previous = providers.putIfAbsent(id, provider);
        if (previous != null && previous != provider) throw new IllegalArgumentException("duplicate context provider: " + id);
        return () -> providers.remove(id, provider);
    }

    public List<String> providerIds() {
        return providers.keySet().stream().sorted().toList();
    }

    public ContextSnapshot collect(ContextRequest request, ModelTokenizer tokenizer) {
        return collect(request, 0, tokenizer);
    }

    public ContextSnapshot collect(ContextRequest request, int modelContextWindow, ModelTokenizer tokenizer) {
        ModelTokenizer effectiveTokenizer = tokenizer == null ? ModelTokenizer.approximate() : tokenizer;
        int budget = modelContextWindow > 0 ? Math.min(maxProviderTokens, modelContextWindow) : maxProviderTokens;
        List<ContextFragment> available = new ArrayList<ContextFragment>();
        List<String> errors = new ArrayList<String>();
        ContextRequest effectiveRequest = request == null ? new ContextRequest(null, "", null, null, null) : request;
        for (Map.Entry<String, ContextProvider> entry : providers.entrySet()) {
            try {
                List<ContextFragment> fragments = entry.getValue().provide(effectiveRequest);
                if (fragments == null) continue;
                for (ContextFragment fragment : fragments) {
                    if (fragment != null) available.add(fragment.withProvider(entry.getKey()));
                }
            } catch (Exception exception) {
                errors.add(entry.getKey() + ": " + (exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage()));
            }
        }
        available.sort(Comparator.comparingInt(ContextFragment::priority).reversed()
                .thenComparing(ContextFragment::providerId).thenComparing(ContextFragment::title));
        List<ContextFragment> selected = new ArrayList<ContextFragment>();
        int tokens = 0;
        boolean truncated = false;
        for (ContextFragment fragment : available) {
            int fragmentTokens = effectiveTokenizer.count(ChatMessage.system(fragment.content()));
            if (tokens + fragmentTokens > budget) {
                truncated = true;
                continue;
            }
            selected.add(fragment);
            tokens += fragmentTokens;
        }
        return new ContextSnapshot(selected, tokens, budget, truncated, errors);
    }

    public String open(String conversationId, String title) throws Exception {
        String normalizedId = conversationId;
        if (conversationId != null && !conversationId.trim().isEmpty()) {
            try {
                normalizedId = UUID.fromString(conversationId.trim()).toString();
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("conversationId must be a UUID", exception);
            }
        }
        String workspaceId = null;
        if (normalizedId != null && !normalizedId.isBlank()) {
            var existing = store.sourceIdentity(normalizedId);
            if (existing != null && !canAccess(existing.workspaceId(), existing.ownerUserId(), existing.visibility()))
                throw new IllegalArgumentException("conversation ID is unavailable");
            if (existing != null && existing.workspaceId() != null) workspaceId = existing.workspaceId();
        }
        if (workspaceId == null && workspaces != null) workspaceId = workspaces.active().id();
        String opened = store.open(normalizedId, title, workspaceId);
        if (workspaces != null && store.workspaceId(opened) == null) {
            store.bindWorkspace(opened, workspaceId);
        }
        return opened;
    }

    /** Create a conversation in the requested accessible workspace, independent of UI selection. */
    public String createInWorkspace(String workspaceId, String title) throws Exception {
        return createInWorkspace(workspaceId, title, null);
    }

    public String createInWorkspace(String workspaceId, String title, String visibility) throws Exception {
        if (workspaces == null || workspaceId == null || workspaceId.isBlank())
            throw new IllegalArgumentException("workspace ID is required");
        String authorized = workspaces.requireAccessible(workspaceId).id();
        var principal = io.github.git13166956007.aster.security.SecurityContext.get();
        String ownerUserId = (principal != null && !"anonymous".equals(principal.userId()))
                ? principal.userId() : null;
        String resolvedVisibility = (visibility == null || visibility.isBlank())
                ? (ownerUserId != null ? ConversationInfo.VISIBILITY_PRIVATE : ConversationInfo.VISIBILITY_WORKSPACE)
                : ConversationInfo.normalizeVisibility(visibility);
        return store.open(null, title, authorized, ownerUserId, resolvedVisibility);
    }

    public ConversationInfo updateVisibility(String conversationId, String visibility) throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        var principal = io.github.git13166956007.aster.security.SecurityContext.get();
        boolean isOwner = identity.ownerUserId() == null
                || (principal != null && identity.ownerUserId().equals(principal.userId()));
        boolean isAdmin = principal != null && principal.isAdmin();
        if (!isOwner && !isAdmin) {
            throw new SecurityException("only conversation owner or admin can change visibility");
        }
        String normalized = ConversationInfo.normalizeVisibility(visibility);
        store.updateVisibility(conversationId, normalized);
        return store.list(Integer.MAX_VALUE).stream().filter(info -> info.id().equals(conversationId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown conversation: " + conversationId));
    }

    public String workspaceId(String conversationId) throws Exception {
        return store.workspaceId(conversationId);
    }

    public List<ConversationInfo> conversations(int limit) throws Exception {
        List<ConversationInfo> visible = new ArrayList<ConversationInfo>();
        int maximum = validLimit(limit);
        if (maximum == 0) return visible;
        for (ConversationInfo info : store.list(Integer.MAX_VALUE)) {
            if (canAccess(info.workspaceId(), info.ownerUserId(), info.visibility())) {
                visible.add(info);
                if (visible.size() >= maximum) break;
            }
        }
        return visible;
    }

    public ConversationInfo rename(String conversationId, String title) throws Exception {
        requireConversation(conversationId);
        String normalizedTitle = title == null ? "" : title.trim();
        if (normalizedTitle.isEmpty()) throw new IllegalArgumentException("conversation title must not be blank");
        store.rename(conversationId, normalizedTitle);
        return store.list(Integer.MAX_VALUE).stream().filter(info -> info.id().equals(conversationId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown conversation: " + conversationId));
    }

    public boolean delete(String conversationId) throws Exception {
        requireConversation(conversationId);
        return store.delete(conversationId);
    }

    public List<ChatMessage> history(String conversationId) throws Exception {
        requireConversation(conversationId);
        return history(conversationId, 0);
    }

    public List<ChatMessage> replay(String conversationId) throws Exception {
        return replayWithIds(conversationId).stream().map(ReplayMessage::message).toList();
    }

    /** Exposes stable session message identifiers for presentation association only. */
    public List<ReplayMessage> replayWithIds(String conversationId) throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        List<ReplayMessage> messages = new ArrayList<>();
        if (!visitSourceMessages(conversationId, new ReplayVisitor() {
            @Override public void reset() { messages.clear(); }
            @Override public void accept(int index, ReplayMessage message) { messages.add(message); }
        })) throw new IllegalArgumentException("unknown conversation: " + conversationId);
        verifySourceWorkspace(conversationId, identity);
        return List.copyOf(messages);
    }

    public record ReplayMessage(String eventId, ChatMessage message) { }

    public ChatMessage userMessage(String conversationId, String eventId) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var identity = requireSourceWorkspace(conversationId);
        var found = new ChatMessage[1];
        if (!visitSourceMessages(conversationId, new ReplayVisitor() {
            @Override public void reset() { found[0] = null; }
            @Override public void accept(int index, ReplayMessage item) {
                if (eventId.equals(item.eventId()) && item.message().role() == ChatMessage.Role.USER) found[0] = item.message();
            }
        }) || found[0] == null) throw new IllegalArgumentException("unknown user message");
        verifySourceWorkspace(conversationId, identity);
        return found[0];
    }

    /** Refuse attachment-bearing forks until their files have an independent lifecycle. */
    public void assertRetryAttachmentsSupported(String conversationId, String eventId) throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        boolean[] found = {false};
        if (!visitSourceMessages(conversationId, new ReplayVisitor() {
            @Override public void reset() { found[0] = false; }
            @Override public void accept(int index, ReplayMessage item) {
                if (found[0]) return;
                if (eventId.equals(item.eventId()) && item.message().role() == ChatMessage.Role.USER) {
                    found[0] = true;
                    return;
                }
                if (!item.message().attachments().isEmpty())
                    throw new UnsupportedRetryAttachmentException();
            }
        }) || !found[0]) throw new IllegalArgumentException("unknown user message");
        verifySourceWorkspace(conversationId, identity);
    }

    public static final class UnsupportedRetryAttachmentException extends IllegalArgumentException {
        public UnsupportedRetryAttachmentException() {
            super("暂不支持重试包含附件历史的消息；请在原会话重新发送并上传附件");
        }
    }

    private interface ReplayVisitor {
        void reset();
        void accept(int index, ReplayMessage message) throws Exception;
        default void summary(ConversationSummary summary) { }
    }

    /** Visits a fixed sequence snapshot in bounded event pages, without collecting the conversation. */
    private boolean visitSourceMessages(String conversationId, ReplayVisitor visitor) throws Exception {
        var log = store.eventLog();
        return visitSourceMessages(conversationId, visitor, log == null ? -1 : log.lastSequence(conversationId));
    }

    private boolean visitSourceMessages(String conversationId, ReplayVisitor visitor, long end) throws Exception {
        var log = store.eventLog();
        visitor.reset();
        if (log == null) {
            if (!store.exists(conversationId)) return false;
            int index = 0;
            for (ChatMessage message : store.replay(conversationId)) visitor.accept(index++, new ReplayMessage(null, message));
            ConversationSummary summary = store.loadSummary(conversationId);
            if (summary != null) visitor.summary(summary);
            return true;
        }
        long cursor = 0;
        int index = 0;
        boolean deleted = false;
        boolean seen = false;
        while (cursor < end) {
            var page = log.read(conversationId, cursor, 16);
            if (page.events().isEmpty()) throw new IllegalStateException("conversation changed during source scan; retry");
            long consumed = cursor;
            for (var event : page.events()) {
                if (event.sequence() > end) {
                    if (consumed < end) throw new IllegalStateException("conversation changed during source scan; retry");
                    return seen && !deleted;
                }
                consumed = event.sequence();
                seen = true;
                String type = event.type();
                if (io.github.git13166956007.aster.session.event.SessionEventTypes.CREATED.equals(type)) {
                    visitor.reset();
                    index = 0;
                    deleted = false;
                } else if (io.github.git13166956007.aster.session.event.SessionEventTypes.DELETED.equals(type)) {
                    visitor.reset();
                    index = 0;
                    deleted = true;
                } else if (!deleted && (io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE.equals(type)
                        || io.github.git13166956007.aster.session.event.SessionEventTypes.ASSISTANT_MESSAGE.equals(type)
                        || io.github.git13166956007.aster.session.event.SessionEventTypes.TOOL_MESSAGE.equals(type))) {
                    visitor.accept(index++, new ReplayMessage(event.id(),
                            io.github.git13166956007.aster.session.event.SessionEventCodec.readMessage(event.payload())));
                } else if (!deleted && io.github.git13166956007.aster.session.event.SessionEventTypes.SUMMARY_UPDATED.equals(type)) {
                    visitor.summary(new ConversationSummary(event.payload().path("content").asString(""),
                            event.payload().path("coveredMessageCount").asInt(0)));
                }
            }
            if (page.nextSequence() <= cursor) throw new IllegalStateException("session event page did not advance");
            cursor = page.nextSequence();
            if (!page.hasMore() && cursor < end)
                throw new IllegalStateException("conversation changed during source scan; retry");
        }
        return seen && !deleted;
    }

    public String fork(String conversationId, String title) throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        return store.fork(conversationId, title == null ? "Fork" : title, identity);
    }

    /** Forks at a persisted user-message event, not at the current end of the conversation. */
    public ConversationStore.ForkedAtMessage forkBeforeUserMessage(String conversationId, String eventId,
                                                                    String title) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var identity = requireSourceWorkspace(conversationId);
        return store.forkBeforeUserMessage(conversationId, title == null ? "Retry" : title, eventId, identity);
    }

    public ConversationStore.RetryBranch createRetryBranch(String conversationId, String eventId) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var identity = requireSourceWorkspace(conversationId);
        return store.createRetryBranch(conversationId, "重试分支", eventId, identity);
    }

    public ConversationStore.RetryBranch createRetryBranch(String conversationId, String eventId, String requestId)
            throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        try { UUID.fromString(requestId); }
        catch (RuntimeException exception) { throw new IllegalArgumentException("retry request ID must be a UUID", exception); }
        var identity = requireSourceWorkspace(conversationId);
        String tenant = io.github.git13166956007.aster.security.TenantContext.get();
        var principal = io.github.git13166956007.aster.security.SecurityContext.get();
        String user = principal == null ? "anonymous" : principal.userId();
        String key = tenant.length() + ":" + tenant + user.length() + ":" + user
                + conversationId.length() + ":" + conversationId + eventId.length() + ":" + eventId + requestId;
        String target = io.github.git13166956007.aster.session.event.SessionEventIds.deterministic("chat-retry", key);
        String targetEvent = io.github.git13166956007.aster.session.event.SessionEventIds.deterministic(
                "chat-user", target + ":" + requestId.trim());
        return store.createRetryBranch(conversationId, "重试分支", eventId, identity, target, targetEvent);
    }

    public List<ConversationStore.RetryVersion> retryVersions(String conversationId, String eventId) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var identity = requireSourceWorkspace(conversationId);
        var result = new ArrayList<ConversationStore.RetryVersion>();
        for (var version : store.retryVersions(conversationId, eventId)) {
            var target = store.sourceIdentity(version.conversationId());
            if (target != null && java.util.Objects.equals(identity.workspaceId(), target.workspaceId())
                    && canAccess(target.workspaceId(), target.ownerUserId(), target.visibility())) result.add(version);
        }
        verifySourceWorkspace(conversationId, identity);
        return List.copyOf(result);
    }

    public List<ConversationSearchResult> search(String conversationId, String query, int limit) throws Exception {
        String normalizedQuery = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalizedQuery.isEmpty()) throw new IllegalArgumentException("query must not be blank");
        if (limit <= 0) return List.of();
        List<ConversationSearchResult> result = new ArrayList<ConversationSearchResult>();
        List<ChatMessage> messages = replay(conversationId);
        for (int index = 0; index < messages.size() && result.size() < limit; index++) {
            ChatMessage message = messages.get(index);
            String content = message.content();
            if (content != null && content.toLowerCase(java.util.Locale.ROOT).contains(normalizedQuery)) {
                result.add(new ConversationSearchResult(conversationId, index, message.role().value(), content));
            }
        }
        return List.copyOf(result);
    }

    public List<ConversationSearchResult> searchAll(String query, int limit) throws Exception {
        String normalizedQuery = query == null ? "" : query.trim();
        if (normalizedQuery.isEmpty()) throw new IllegalArgumentException("query must not be blank");
        int max = validLimit(limit);
        if (max == 0) return List.of();
        java.util.Set<String> accessible = new java.util.HashSet<String>();
        for (ConversationInfo info : store.list(Integer.MAX_VALUE)) {
            if (canAccess(info.workspaceId(), info.ownerUserId(), info.visibility())) accessible.add(info.id());
        }
        List<ConversationSearchResult> result = new ArrayList<ConversationSearchResult>();
        for (ConversationSearchResult item : store.search(normalizedQuery, Integer.MAX_VALUE)) {
            if (accessible.contains(item.conversationId())) {
                result.add(item);
                if (result.size() == max) break;
            }
        }
        return List.copyOf(result);
    }

    private void requireConversation(String conversationId) throws Exception {
        requireSourceWorkspace(conversationId);
    }

    private ConversationStore.SourceIdentity requireSourceWorkspace(String conversationId) throws Exception {
        if (conversationId == null || conversationId.isBlank())
            throw new IllegalArgumentException("unknown conversation: " + conversationId);
        var identity = store.sourceIdentity(conversationId);
        if (identity == null || identity.generation() == null || identity.generation().isBlank()
                || !canAccess(identity.workspaceId(), identity.ownerUserId(), identity.visibility()))
            throw new IllegalArgumentException("unknown conversation: " + conversationId);
        return identity;
    }

    private void verifySourceWorkspace(String conversationId, ConversationStore.SourceIdentity expected) throws Exception {
        var current = store.sourceIdentity(conversationId);
        if (!expected.equals(current) || current == null
                || !canAccess(current.workspaceId(), current.ownerUserId(), current.visibility()))
            throw new IllegalStateException("conversation changed during source scan; retry");
    }

    private boolean canAccess(String workspaceId) {
        if (workspaces == null) return true;
        if (workspaceId == null || workspaceId.isBlank()) {
            var principal = io.github.git13166956007.aster.security.SecurityContext.get();
            return principal != null && principal.isAdmin();
        }
        return workspaces.membership(workspaceId) != null;
    }

    private boolean canAccess(String workspaceId, String ownerUserId, String visibility) {
        var principal = io.github.git13166956007.aster.security.SecurityContext.get();
        if (principal != null && principal.isAdmin()) return true;
        String vis = visibility == null || visibility.isBlank()
                ? ConversationInfo.VISIBILITY_WORKSPACE : visibility.toUpperCase(java.util.Locale.ROOT);
        if (ConversationInfo.VISIBILITY_TENANT.equals(vis)) {
            return true;
        }
        if (ConversationInfo.VISIBILITY_PRIVATE.equals(vis)) {
            boolean ownerMatches = ownerUserId == null || ownerUserId.isBlank()
                    || (principal != null && ownerUserId.equals(principal.userId()));
            if (!ownerMatches) return false;
            return canAccess(workspaceId);
        }
        return canAccess(workspaceId);
    }

    public void assertAccessible(String conversationId) throws Exception {
        requireConversation(conversationId);
    }

    private static int validLimit(int limit) {
        if (limit <= 0) return 0;
        return Math.min(limit, 200);
    }

    public List<ChatMessage> history(String conversationId, int modelContextWindow) throws Exception {
        requireConversation(conversationId);
        return window(conversationId, modelContextWindow).messages();
    }

    public List<ChatMessage> history(String conversationId, int modelContextWindow, ModelTokenizer tokenizer)
            throws Exception {
        requireConversation(conversationId);
        return window(conversationId, modelContextWindow, tokenizer).messages();
    }

    public ContextWindow window(String conversationId) throws Exception {
        return window(conversationId, 0);
    }

    public ContextWindow window(String conversationId, int modelContextWindow) throws Exception {
        return window(conversationId, modelContextWindow, ModelTokenizer.approximate());
    }

    public ContextWindow window(String conversationId, int modelContextWindow, ModelTokenizer tokenizer) throws Exception {
        return windowAt(conversationId, modelContextWindow, tokenizer, null);
    }

    /** Builds a bounded model history strictly before one persisted user-message event. */
    public ContextWindow windowBeforeUserMessage(String conversationId, String eventId,
                                                 int modelContextWindow, ModelTokenizer tokenizer) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var identity = requireSourceWorkspace(conversationId);
        var log = store.eventLog();
        if (log == null) throw new UnsupportedOperationException("retry requires a persisted event log");
        long last = log.lastSequence(conversationId);
        long cursor = 0;
        Long before = null;
        while (cursor < last && before == null) {
            var page = log.read(conversationId, cursor, 16);
            if (page.events().isEmpty()) throw new IllegalStateException("conversation changed during source scan; retry");
            for (var event : page.events()) {
                if (event.sequence() > last) break;
                if (event.id().equals(eventId)) {
                    if (!io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE.equals(event.type()))
                        throw new IllegalArgumentException("unknown user message");
                    before = event.sequence() - 1;
                    break;
                }
            }
            if (page.nextSequence() <= cursor) throw new IllegalStateException("session event page did not advance");
            cursor = page.nextSequence();
            if (!page.hasMore() && cursor < last && before == null)
                throw new IllegalStateException("conversation changed during source scan; retry");
        }
        if (before == null) throw new IllegalArgumentException("unknown user message");
        verifySourceWorkspace(conversationId, identity);
        ContextWindow result = windowAt(conversationId, modelContextWindow, tokenizer, before);
        verifySourceWorkspace(conversationId, identity);
        return result;
    }

    private ContextWindow windowAt(String conversationId, int modelContextWindow, ModelTokenizer tokenizer, Long end)
            throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        ModelTokenizer effectiveTokenizer = tokenizer == null ? ModelTokenizer.approximate() : tokenizer;
        class WindowVisitor implements ReplayVisitor {
            final java.util.ArrayDeque<ChatMessage> tail = new java.util.ArrayDeque<>();
            int count;
            ConversationSummary latest;
            @Override public void reset() { tail.clear(); count = 0; latest = null; }
            @Override public void accept(int index, ReplayMessage source) {
                count++;
                if (tail.size() >= maxHistoryMessages) tail.removeFirst();
                tail.addLast(source.message());
            }
            @Override public void summary(ConversationSummary value) {
                if (latest == null || value.coveredMessageCount() >= latest.coveredMessageCount()) latest = value;
            }
        }
        var snapshot = new WindowVisitor();
        if (!(end == null ? visitSourceMessages(conversationId, snapshot)
                : visitSourceMessages(conversationId, snapshot, end)))
            throw new IllegalArgumentException("unknown conversation: " + conversationId);
        verifySourceWorkspace(conversationId, identity);
        List<ChatMessage> loaded = new ArrayList<>(snapshot.tail);
        int historyStart = snapshot.count - loaded.size();
        int contextTokens = modelContextWindow > 0 ? Math.min(maxContextTokens, modelContextWindow) : maxContextTokens;
        if (loaded.isEmpty()) return new ContextWindow(List.of(), 0, contextTokens, false);

        ConversationSummary summary = snapshot.latest;
        ChatMessage summaryMessage = summary == null ? null
                : ChatMessage.system("Conversation summary:\n" + summary.content());
        int summaryTokens = summaryMessage == null ? 0 : effectiveTokenizer.count(summaryMessage);
        boolean includeSummary = summaryMessage != null && summaryTokens <= contextTokens;
        if (includeSummary && snapshot.count > summary.coveredMessageCount()
                && summaryTokens + effectiveTokenizer.count(loaded.get(loaded.size() - 1)) > contextTokens) {
            includeSummary = false;
        }
        int messageBudget = includeSummary ? contextTokens - summaryTokens : contextTokens;
        List<ChatMessage> selected = new java.util.ArrayList<ChatMessage>();
        int tokens = 0;
        boolean truncated = historyStart > 0;
        int covered = !includeSummary ? 0 : Math.min(summary.coveredMessageCount(), snapshot.count);
        int cursor = loaded.size() - 1;
        while (cursor >= 0 && historyStart + cursor < covered) cursor--;
        for (int index = cursor; index >= 0; index--) {
            int absoluteIndex = historyStart + index;
            if (absoluteIndex < covered) break;
            ChatMessage message = loaded.get(index);
            int messageTokens = effectiveTokenizer.count(message);
            if (tokens + messageTokens > messageBudget) {
                if (selected.isEmpty()) throw new IllegalStateException(
                        "latest conversation message exceeds the model context budget");
                truncated = true;
                break;
            }
            selected.add(0, message);
            tokens += messageTokens;
        }
        if (selected.size() < loaded.size()) truncated = true;
        if (includeSummary) {
            selected.add(0, summaryMessage);
            tokens += summaryTokens;
            if (summary.coveredMessageCount() > 0) truncated = true;
        }
        List<ChatMessage> normalized = ChatMessage.normalizeForModel(selected);
        if (normalized.size() != selected.size()) truncated = true;
        return new ContextWindow(normalized, effectiveTokenizer.count(normalized), contextTokens, truncated);
    }

    /** Finds source messages by text and returns event IDs and small surrounding windows. */
    public List<java.util.Map<String, Object>> searchSource(String conversationId, String query, int limit)
            throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        if (query == null || query.isBlank()) throw new IllegalArgumentException("query must not be blank");
        if (query.length() > 1000) throw new IllegalArgumentException("query must not exceed 1000 characters");
        int max = Math.max(1, Math.min(limit, 50));
        String needle = query;
        List<java.util.Map<String, Object>> result = new ArrayList<java.util.Map<String, Object>>();
        boolean exists = visitSourceMessages(conversationId, new ReplayVisitor() {
          @Override public void reset() { result.clear(); }
          @Override public void accept(int index, ReplayMessage source) {
            if (result.size() >= max) return;
            String content = source.message().content();
            if (content != null && indexOfIgnoreCase(content, needle) >= 0) {
                result.add(java.util.Map.of(
                        "eventId", checkedEventId(source.eventId()),
                        "messageIndex", index,
                        "role", source.message().role().value(),
                        "field", "content",
                        "snippet", snippet(content, needle)));
            }
            var calls = source.message().toolCalls();
            for (int callIndex = 0; callIndex < calls.size() && result.size() < max; callIndex++) {
                String arguments = String.valueOf(calls.get(callIndex).arguments());
                if (indexOfIgnoreCase(arguments, needle) >= 0) {
                    result.add(java.util.Map.of(
                            "eventId", checkedEventId(source.eventId()),
                            "messageIndex", index, "role", source.message().role().value(),
                            "field", "toolArguments", "callIndex", callIndex,
                            "snippet", snippet(arguments, needle)));
                }
            }
          }
        });
        if (!exists) throw new IllegalArgumentException("unknown conversation: " + conversationId);
        verifySourceWorkspace(conversationId, identity);
        return result;
    }

    /** Returns a bounded character page of one source message or one tool-call argument body. */
    public SourcePage readSourcePage(String conversationId, int messageIndex, String field, int callIndex,
                                     int offset, int limit) throws Exception {
        return readSourcePage(conversationId, messageIndex, field, callIndex, offset, limit, null);
    }

    public SourcePage readSourcePage(String conversationId, int messageIndex, String field, int callIndex,
                                     int offset, int limit, String expectedEventId) throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        if (messageIndex < 0) throw new IllegalArgumentException("messageIndex is outside the conversation");
        class Selection implements ReplayVisitor {
            ReplayMessage selected;
            int previousAssistant = -1;
            java.util.Set<String> previousCalls = java.util.Set.of();
            java.util.Set<String> selectedCalls = java.util.Set.of();
            boolean collecting;
            final List<Integer> related = new ArrayList<>();

            @Override public void reset() {
                selected = null;
                previousAssistant = -1;
                previousCalls = java.util.Set.of();
                selectedCalls = java.util.Set.of();
                collecting = false;
                related.clear();
            }

            @Override public void accept(int index, ReplayMessage source) {
                ChatMessage value = source.message();
                if (collecting && index > messageIndex) {
                    if (value.role() != ChatMessage.Role.TOOL) collecting = false;
                    else if (related.size() < 50 && selectedCalls.contains(value.toolCallId())) related.add(index);
                }
                if (index == messageIndex) {
                    selected = source;
                    if (value.role() == ChatMessage.Role.TOOL && value.toolCallId() != null) {
                        if (previousAssistant >= 0 && previousCalls.contains(value.toolCallId())) related.add(previousAssistant);
                    } else if (!value.toolCalls().isEmpty()) {
                        selectedCalls = value.toolCalls().stream().map(io.github.git13166956007.aster.agent.ToolCall::id)
                                .collect(java.util.stream.Collectors.toSet());
                        collecting = true;
                    }
                }
                if (value.role() == ChatMessage.Role.ASSISTANT) {
                    previousAssistant = index;
                    previousCalls = value.toolCalls().stream().map(io.github.git13166956007.aster.agent.ToolCall::id)
                            .collect(java.util.stream.Collectors.toSet());
                } else if (value.role() != ChatMessage.Role.TOOL) {
                    previousAssistant = -1;
                    previousCalls = java.util.Set.of();
                }
            }
        }
        Selection selection = new Selection();
        if (!visitSourceMessages(conversationId, selection))
            throw new IllegalArgumentException("unknown conversation: " + conversationId);
        verifySourceWorkspace(conversationId, identity);
        var source = selection.selected;
        if (source == null) throw new IllegalArgumentException("messageIndex is outside the conversation");
        String eventId = checkedEventId(source.eventId());
        if (expectedEventId != null && !expectedEventId.isBlank() && !expectedEventId.equals(eventId))
            throw new IllegalArgumentException("source message changed since it was read; search again");
        ChatMessage message = source.message();
        String selectedField = field == null || field.isBlank() ? "content" : field;
        String content;
        if ("content".equals(selectedField)) {
            content = message.content() == null ? "" : message.content();
        } else if ("toolArguments".equals(selectedField)) {
            if (callIndex < 0 || callIndex >= message.toolCalls().size()) {
                throw new IllegalArgumentException("callIndex is outside the message tool calls");
            }
            content = String.valueOf(message.toolCalls().get(callIndex).arguments());
        } else {
            throw new IllegalArgumentException("field must be content or toolArguments");
        }
        if (offset < 0 || offset > content.length()) throw new IllegalArgumentException("offset is outside the source");
        int boundedLimit = Math.max(1, Math.min(limit, 4000));
        int start = offset;
        if (start > 0 && start < content.length() && Character.isLowSurrogate(content.charAt(start))
                && Character.isHighSurrogate(content.charAt(start - 1))) start--;
        int end = Math.min(content.length(), start + boundedLimit);
        if (end < content.length() && end > start && Character.isHighSurrogate(content.charAt(end - 1))
                && Character.isLowSurrogate(content.charAt(end))) end--;
        if (end == start && end < content.length()) end = Math.min(content.length(), start + 2);
        List<java.util.Map<String, Object>> calls = new ArrayList<>();
        for (int i = 0; i < Math.min(message.toolCalls().size(), 50); i++) {
            var call = message.toolCalls().get(i);
            String callId = call.id() == null ? "" : call.id();
            String callName = call.name() == null ? "" : call.name();
            calls.add(java.util.Map.of("index", i, "id", callId.substring(0, Math.min(256, callId.length())),
                    "name", callName.substring(0, Math.min(256, callName.length())),
                    "argumentsLength", String.valueOf(call.arguments()).length()));
        }
        return new SourcePage(source.eventId() == null ? null : eventId, messageIndex,
                message.role().value(), selectedField, callIndex,
                message.toolCallId() == null ? null : boundedMetadata(message.toolCallId()), calls, List.copyOf(selection.related), start, end, content.length(),
                end < content.length(), content.substring(start, end));
    }

    public record SourcePage(String eventId, int messageIndex, String role, String field, int callIndex,
                             String toolCallId, List<java.util.Map<String, Object>> toolCalls,
                             List<Integer> relatedMessageIndexes, int offset, int nextOffset,
                             int totalCharacters, boolean hasMore, String content) { }

    /** Reads a bounded source window around a message/event and preserves tool call association. */
    public ContextWindow readSourceWindow(String conversationId, int messageIndex, int before, int after,
                                          ModelTokenizer tokenizer) throws Exception {
        requireConversation(conversationId);
        var messages = replayWithIds(conversationId);
        if (messageIndex < 0 || messageIndex >= messages.size()) {
            throw new IllegalArgumentException("messageIndex is outside the conversation");
        }
        int start = Math.max(0, messageIndex - Math.max(0, Math.min(before, 20)));
        int end = Math.min(messages.size(), messageIndex + Math.max(1, Math.min(after, 20)) + 1);
        ModelTokenizer effective = tokenizer == null ? ModelTokenizer.approximate() : tokenizer;
        List<ChatMessage> selected = new ArrayList<ChatMessage>();
        int budget = Math.max(128, Math.min(maxContextTokens, 2000));
        int tokens = 0;
        int lastSelected = start - 1;
        for (int index = start; index < end; index++) {
            ChatMessage message = messages.get(index).message();
            int next = effective.count(message);
            if (next > budget) {
                if (index <= messageIndex) return new ContextWindow(List.of(), 0, budget, true);
                break;
            }
            if (tokens + next > budget) {
                if (index > messageIndex) break;
                selected.clear();
                tokens = 0;
                start = index;
            }
            selected.add(message);
            tokens += next;
            lastSelected = index;
        }
        // Keep complete tool-call groups at the window edges. A compressed
        // conversation must be able to reopen the exact source without an
        // orphaned assistant tool call or tool result.
        boolean expandedBackward = true;
        while (start > 0 && !selected.isEmpty()
                && selected.get(0).role() == ChatMessage.Role.TOOL) {
            ChatMessage previous = messages.get(--start).message();
            if (tokens + effective.count(previous) > budget) return new ContextWindow(List.of(), 0, budget, true);
            selected.add(0, previous);
            tokens += effective.count(previous);
        }
        int tail = lastSelected;
        while (tail + 1 < messages.size() && !selected.isEmpty()
                && selected.get(selected.size() - 1).role() == ChatMessage.Role.ASSISTANT
                && !selected.get(selected.size() - 1).toolCalls().isEmpty()) {
            ChatMessage nextMessage = messages.get(++tail).message();
            if (tokens + effective.count(nextMessage) > budget) return new ContextWindow(List.of(), 0, budget, true);
            selected.add(nextMessage);
            tokens += effective.count(nextMessage);
        }
        for (int index = 0; index < selected.size(); index++) {
            ChatMessage message = selected.get(index);
            if (message.role() != ChatMessage.Role.ASSISTANT || message.toolCalls().isEmpty()) continue;
            java.util.Set<String> expected = new java.util.HashSet<String>();
            message.toolCalls().forEach(call -> expected.add(call.id()));
            java.util.Set<String> received = new java.util.HashSet<String>();
            int cursor = index + 1;
            while (cursor < selected.size() && selected.get(cursor).role() == ChatMessage.Role.TOOL) {
                if (selected.get(cursor).toolCallId() != null) received.add(selected.get(cursor).toolCallId());
                cursor++;
            }
            if (!received.containsAll(expected) && cursor > index + 1) {
                selected.clear();
                break;
            }
        }
        return new ContextWindow(selected, tokens, budget, tail + 1 < messages.size());
    }

    private static int indexOfIgnoreCase(String content, String needle) {
        for (int i = 0; i <= content.length() - needle.length(); i++) {
            if (content.regionMatches(true, i, needle, 0, needle.length())) return i;
        }
        return -1;
    }

    private static String boundedMetadata(String value) {
        if (value == null) return "";
        int end = Math.min(256, value.length());
        if (end < value.length() && end > 0 && Character.isHighSurrogate(value.charAt(end - 1))
                && Character.isLowSurrogate(value.charAt(end))) end--;
        return value.substring(0, end);
    }

    private static String checkedEventId(String value) {
        if (value == null) return "";
        if (value.length() > 256) throw new IllegalArgumentException("source event ID is too long");
        return value;
    }

    private static String snippet(String content, String needle) {
        int position = indexOfIgnoreCase(content, needle);
        int start = Math.max(0, position - 120);
        if (start > 0 && Character.isLowSurrogate(content.charAt(start))
                && Character.isHighSurrogate(content.charAt(start - 1))) start--;
        int end = Math.min(content.length(), start + 400);
        if (end < content.length() && end > start && Character.isHighSurrogate(content.charAt(end - 1))
                && Character.isLowSurrogate(content.charAt(end))) end--;
        return (start > 0 ? "..." : "") + content.substring(start, end) + (end < content.length() ? "..." : "");
    }

    public void append(String conversationId, ChatMessage message) throws Exception {
        requireConversation(conversationId);
        store.append(conversationId, message);
    }

    public void append(String conversationId, String eventId, ChatMessage message) throws Exception {
        requireConversation(conversationId);
        store.append(conversationId, eventId, message);
    }

    public void appendRunMessage(String conversationId, String runId, int index, ChatMessage message) throws Exception {
        if (runId == null || runId.isBlank()) { append(conversationId, message); return; }
        StringBuilder key = new StringBuilder(message.role().value()).append('|')
                .append(message.content()).append('|').append(message.reasoningContent()).append('|')
                .append(message.toolCallId());
        for (var call : message.toolCalls()) {
            key.append('|').append(call.id()).append('|').append(call.name()).append('|').append(call.arguments());
        }
        append(conversationId, io.github.git13166956007.aster.session.event.SessionEventIds.deterministic(
                "run-message", runId + ":" + index + ":" + key), message);
    }

    /**
     * Create or advance a rolling model-generated summary without rewriting the raw conversation.
     */
    public boolean compact(String conversationId, ChatModel model, String apiKey, String modelId) throws Exception {
        return compact(conversationId, model, apiKey, modelId, 0);
    }

    public boolean compact(String conversationId, ChatModel model, String apiKey, String modelId,
                           int modelContextWindow) throws Exception {
        return compact(conversationId, model, apiKey, modelId, modelContextWindow, ModelTokenizer.approximate());
    }

    public boolean compact(String conversationId, ChatModel model, String apiKey, String modelId,
                           int modelContextWindow, ModelTokenizer tokenizer) throws Exception {
        return compact(conversationId, model, apiKey, modelId, modelContextWindow, tokenizer, false);
    }

    public boolean compact(String conversationId, ChatModel model, String apiKey, String modelId,
                           int modelContextWindow, ModelTokenizer tokenizer, boolean manual) throws Exception {
        var identity = requireSourceWorkspace(conversationId);
        ModelTokenizer effectiveTokenizer = tokenizer == null ? ModelTokenizer.approximate() : tokenizer;
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalArgumentException("conversationId must not be blank");
        }
        if (model == null) throw new IllegalArgumentException("model must not be null");
        io.github.git13166956007.aster.hook.HookEngine hooks = this.hookEngine;
        if (hooks != null) {
            var payload = new tools.jackson.databind.ObjectMapper().createObjectNode();
            payload.put("conversationId", conversationId);
            payload.put("manual", manual);
            if (hooks.evaluate(io.github.git13166956007.aster.hook.HookEvent.PRE_COMPACT, "context_compact", payload).blocked()) {
                return false;
            }
        }
        var log = store.eventLog();
        if (log == null) throw new UnsupportedOperationException("compaction requires a paged event log");
        long end = log.lastSequence(conversationId);
        int contextTokens = modelContextWindow > 0 ? Math.min(maxContextTokens, modelContextWindow) : maxContextTokens;
        class Stats implements ReplayVisitor {
            int count;
            long tokens;
            ConversationSummary previous;
            final java.util.Set<String> pendingToolCalls = new java.util.HashSet<>();
            boolean invalidToolGroup;
            public void reset() {
                count = 0; tokens = 0; previous = null;
                pendingToolCalls.clear(); invalidToolGroup = false;
            }
            public void accept(int index, ReplayMessage source) {
                count++;
                ChatMessage message = source.message();
                tokens = Math.min((long) contextTokens + 1, tokens + checkedTokens(effectiveTokenizer, message));
                if (message.role() == ChatMessage.Role.TOOL) {
                    if (message.toolCallId() == null || !pendingToolCalls.remove(message.toolCallId()))
                        invalidToolGroup = true;
                    return;
                }
                if (!pendingToolCalls.isEmpty()) invalidToolGroup = true;
                pendingToolCalls.clear();
                if (message.role() == ChatMessage.Role.ASSISTANT) {
                    for (var call : message.toolCalls()) {
                        if (call == null || call.id() == null || call.id().isBlank()
                                || !pendingToolCalls.add(call.id())) invalidToolGroup = true;
                    }
                }
            }
            public void summary(ConversationSummary value) {
                if (previous == null || value.coveredMessageCount() >= previous.coveredMessageCount()) previous = value;
            }
        }
        Stats stats = new Stats();
        if (!visitSourceMessages(conversationId, stats, end)) throw new IllegalArgumentException("unknown conversation: " + conversationId);
        verifySourceWorkspace(conversationId, identity);
        if (stats.count == 0 || (!manual && stats.tokens <= contextTokens)) return false;
        if (stats.invalidToolGroup || !stats.pendingToolCalls.isEmpty())
            throw new IllegalStateException("cannot compact an incomplete or invalid tool-call group");
        int covered = stats.previous == null ? 0 : Math.max(0, Math.min(stats.previous.coveredMessageCount(), stats.count));
        if (covered == stats.count) return false;
        int sliceBytes = Math.max(1, Math.min(65536, contextTokens / 3));
        int summaryBudget = Math.max(1, Math.min(contextTokens / 2, 4000));
        class Compactor implements ReplayVisitor {
            String handoff;
            StringBuilder transcript;
            int start;
            int last;
            boolean emptyResponse;
            public void reset() {
                handoff = stats.previous == null ? "" : limitHandoff(stats.previous.content(), effectiveTokenizer, summaryBudget);
                transcript = new StringBuilder();
                start = -1;
                last = -1;
                emptyResponse = false;
            }
            void add(String content) {
                handoff = boundedHandoffs(handoff.isBlank() ? List.of(content) : List.of(handoff, content),
                        effectiveTokenizer, summaryBudget);
            }
            void complete(String text, int from, int to) throws Exception {
                if (emptyResponse) return;
                String instruction = "Summarize this slice independently. Preserve goals, decisions, constraints, identifiers, results and next steps. Source remains available.";
                String prefix = "Messages " + from + " through " + to + ":\n";
                int offset = 0;
                while (offset < text.length()) {
                    int prefixBytes = prefix.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                    int next = boundedUtf8End(text, offset, Math.max(1, sliceBytes - prefixBytes));
                    List<ChatMessage> prompt;
                    while (true) {
                        prompt = List.of(ChatMessage.system(instruction), ChatMessage.user(prefix + text.substring(offset, next)));
                        long promptTokens = 0;
                        for (ChatMessage message : prompt) promptTokens += checkedTokens(effectiveTokenizer, message);
                        if (promptTokens <= contextTokens) break;
                        int points = text.codePointCount(offset, next);
                        if (points <= 1) throw new IllegalStateException("model context budget is too small for the compaction prompt");
                        next = text.offsetByCodePoints(offset, Math.max(1, points / 2));
                    }
                    verifySourceWorkspace(conversationId, identity);
                    ModelResponse response = model.complete(prompt, List.<ToolDefinition>of(), apiKey, modelId);
                    String content = response.content() == null ? "" : response.content().trim();
                    if (content.isEmpty()) { emptyResponse = true; return; }
                    add(content);
                    offset = next;
                }
            }
            void flush() throws Exception {
                if (start >= 0) complete(transcript.toString(), start, last);
                transcript.setLength(0);
                start = -1;
            }
            public void accept(int index, ReplayMessage source) throws Exception {
                if (index < covered || emptyResponse) return;
                StringBuilder candidate = new StringBuilder();
                appendTranscript(candidate, source.message());
                String value = candidate.toString();
                if (value.length() > sliceBytes) {
                    flush();
                    complete(value, index, index);
                    return;
                }
                int bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                if (start >= 0 && (long) transcript.length() + bytes > sliceBytes) flush();
                if (start < 0) start = index;
                last = index;
                transcript.append(value);
                if (bytes > sliceBytes) flush();
            }
        }
        Compactor compactor = new Compactor();
        if (!visitSourceMessages(conversationId, compactor, end)) throw new IllegalArgumentException("unknown conversation: " + conversationId);
        compactor.flush();
        verifySourceWorkspace(conversationId, identity);
        if (compactor.emptyResponse) return false;
        return store.saveSummaryIfNewer(conversationId, new ConversationSummary(compactor.handoff, stats.count), identity);
    }

    private static int boundedUtf8End(String value, int start, int byteLimit) {
        int cursor = start;
        int bytes = 0;
        while (cursor < value.length()) {
            int point = value.codePointAt(cursor);
            int size = point <= 0x7f ? 1 : point <= 0x7ff ? 2 : point <= 0xffff ? 3 : 4;
            if (bytes + size > byteLimit && cursor > start) break;
            bytes += size;
            cursor += Character.charCount(point);
        }
        return cursor;
    }

    private static String boundedHandoffs(List<String> sections, ModelTokenizer tokenizer, int tokenBudget) {
        String combined = "";
        for (String section : sections) {
            String next = limitHandoff(section, tokenizer, tokenBudget);
            String candidate = combined.isBlank() ? next : combined + "\n\n" + next;
            if (checkedTokens(tokenizer, ChatMessage.system(candidate)) > tokenBudget
                    || candidate.length() > Math.min(65536L, Math.max(256L, (long) tokenBudget * 16))) {
                candidate = "[older handoffs omitted; see source]\n" + next;
            }
            combined = limitHandoff(candidate, tokenizer, tokenBudget);
        }
        return combined;
    }

    private static String limitHandoff(String text, ModelTokenizer tokenizer, int tokenBudget) {
        String value = text == null ? "" : text.trim();
        int cap = (int) Math.min(65536L, Math.max(256L, (long) tokenBudget * 16));
        boolean truncated = value.length() > cap;
        int end = Math.min(value.length(), cap);
        if (end < value.length() && end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        String marker = "\n[truncated; see source]";
        while (true) {
            String result = value.substring(0, end) + (truncated ? marker : "");
            if (checkedTokens(tokenizer, ChatMessage.system(result)) <= tokenBudget) return result;
            truncated = true;
            if (end == 0) throw new IllegalStateException("model context budget is too small for a handoff");
            int points = value.codePointCount(0, end);
            end = value.offsetByCodePoints(0, points / 2);
        }
    }

    private static int checkedTokens(ModelTokenizer tokenizer, ChatMessage message) {
        int count = tokenizer.count(message);
        if (count < 0) throw new IllegalStateException("tokenizer returned a negative token count");
        return count;
    }

    private static void appendTranscript(StringBuilder transcript, ChatMessage message) {
        transcript.append(message.role().value()).append(": ");
        if (message.toolCallId() != null && !message.toolCallId().isBlank())
            transcript.append("[tool call id ").append(message.toolCallId()).append("] ");
        if (message.reasoningContent() != null && !message.reasoningContent().isBlank()) {
            transcript.append("[reasoning] ").append(message.reasoningContent()).append(" ");
        }
        if (message.content() != null) transcript.append(message.content());
        for (io.github.git13166956007.aster.agent.ToolCall call : message.toolCalls()) {
            transcript.append(" [tool call ").append(call.id()).append(" ").append(call.name()).append(" ")
                    .append(call.arguments()).append(']');
        }
        transcript.append('\n');
    }
}
