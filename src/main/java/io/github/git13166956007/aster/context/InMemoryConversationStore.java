package io.github.git13166956007.aster.context;

import io.github.git13166956007.aster.agent.ChatMessage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.ObjectMapper;
import io.github.git13166956007.aster.session.event.InMemorySessionEventLog;
import io.github.git13166956007.aster.session.event.SessionEventCodec;
import io.github.git13166956007.aster.session.event.SessionEventLog;
import io.github.git13166956007.aster.session.event.SessionEventProjection;
import io.github.git13166956007.aster.session.event.SessionEventTypes;

public final class InMemoryConversationStore implements ConversationStore {
    private record TenantConversation(String tenant, String id) { }
    private static TenantConversation key(String id) {
        return new TenantConversation(io.github.git13166956007.aster.security.TenantContext.get(), id);
    }
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final InMemorySessionEventLog eventLog = new InMemorySessionEventLog();
    private final ConcurrentHashMap<TenantConversation, ConversationInfo> infos = new ConcurrentHashMap<>();
    private record RetryGroup(String tenant, String conversationId, String eventId) { }
    private final java.util.Map<RetryGroup, List<RetryVersion>> retryGroups = new java.util.HashMap<>();

    @Override
    public String open(String conversationId, String title) throws Exception {
        return open(conversationId, title, null);
    }

    @Override
    public synchronized String open(String conversationId, String title, String workspaceId) throws Exception {
        return open(conversationId, title, workspaceId, null, ConversationInfo.VISIBILITY_WORKSPACE);
    }

    @Override
    public synchronized String open(String conversationId, String title, String workspaceId,
                                    String ownerUserId, String visibility) throws Exception {
        String id = conversationId == null || conversationId.trim().isEmpty()
                ? UUID.randomUUID().toString() : conversationId.trim();
        String normalizedTitle = title == null || title.trim().isEmpty() ? "New conversation" : title.trim();
        String normalizedVisibility = ConversationInfo.normalizeVisibility(visibility);
        String resolvedOwner = resolveOwner(ownerUserId);
        Instant now = Instant.now();
        ConversationInfo existing = infos.get(key(id));
        if (existing != null && !eventLog.activeSession(id))
            throw new IllegalArgumentException("conversation ID is unavailable");
        if (existing != null && workspaceId != null && existing.workspaceId() != null
                && !existing.workspaceId().equals(workspaceId)) {
            throw new IllegalArgumentException("conversation belongs to another workspace");
        }
        if (infos.putIfAbsent(key(id), new ConversationInfo(id, normalizedTitle, 0, now, now,
                workspaceId, resolvedOwner, normalizedVisibility)) == null) {
            eventLog.append(id, SessionEventTypes.CREATED, objectMapper.createObjectNode().put("title", normalizedTitle));
        }
        return id;
    }

    @Override
    public synchronized void updateVisibility(String conversationId, String visibility) {
        ConversationInfo current = requireInfo(conversationId);
        String normalized = ConversationInfo.normalizeVisibility(visibility);
        infos.put(key(conversationId), new ConversationInfo(current.id(), current.title(), current.messageCount(),
                current.createdAt(), Instant.now(), current.workspaceId(), current.ownerUserId(), normalized));
    }

    private static String resolveOwner(String ownerUserId) {
        if (ownerUserId != null && !ownerUserId.isBlank()) return ownerUserId.trim();
        var principal = io.github.git13166956007.aster.security.SecurityContext.get();
        if (principal != null && !"anonymous".equals(principal.userId())) return principal.userId();
        return null;
    }

    @Override
    public String workspaceId(String conversationId) {
        ConversationInfo info = infos.get(key(conversationId));
        return info == null ? null : info.workspaceId();
    }

    @Override
    public synchronized void bindWorkspace(String conversationId, String workspaceId) {
        ConversationInfo current = requireInfo(conversationId);
        if (current.workspaceId() != null && !current.workspaceId().equals(workspaceId)) {
            throw new IllegalArgumentException("conversation belongs to another workspace");
        }
        infos.put(key(conversationId), new ConversationInfo(current.id(), current.title(), current.messageCount(),
                current.createdAt(), current.updatedAt(), workspaceId, current.ownerUserId(), current.visibility()));
    }

    @Override
    public SessionEventLog eventLog() { return eventLog; }

    @Override
    public List<ConversationInfo> list(int limit) throws Exception {
        if (limit <= 0) return List.of();
        List<ConversationInfo> projected = new ArrayList<ConversationInfo>();
        for (TenantConversation entry : infos.keySet()) {
            if (!entry.tenant().equals(io.github.git13166956007.aster.security.TenantContext.get())) continue;
            ConversationInfo info = projectedInfo(entry.id());
            if (info != null) projected.add(info);
        }
        return projected.stream()
                .sorted(Comparator.comparing(ConversationInfo::updatedAt).reversed()
                        .thenComparing(ConversationInfo::id))
                .limit(limit)
                .toList();
    }

    @Override
    public synchronized void rename(String conversationId, String title) throws Exception {
        ConversationInfo current = requireInfo(conversationId);
        infos.put(key(conversationId), new ConversationInfo(current.id(), title.trim(), current.messageCount(),
                current.createdAt(), Instant.now(), current.workspaceId(), current.ownerUserId(), current.visibility()));
        eventLog.append(conversationId, SessionEventTypes.RENAMED,
                objectMapper.createObjectNode().put("title", title.trim()));
    }

    @Override
    public synchronized boolean delete(String conversationId) throws Exception {
        if (!exists(conversationId)) return false;
        eventLog.append(conversationId, SessionEventTypes.DELETED, objectMapper.createObjectNode());
        String tenant = io.github.git13166956007.aster.security.TenantContext.get();
        retryGroups.replaceAll((group, versions) -> group.tenant().equals(tenant)
                ? versions.stream().filter(version -> !version.conversationId().equals(conversationId)).toList() : versions);
        retryGroups.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        return true;
    }

    @Override
    public List<ChatMessage> load(String conversationId, int limit) throws Exception {
        if (!infos.containsKey(key(conversationId))) return List.of();
        List<io.github.git13166956007.aster.session.event.SessionEvent> events = eventLog.read(conversationId);
        List<ChatMessage> messages = SessionEventProjection.messages(events);
        if (limit <= 0) return List.of();
        int from = Math.max(0, messages.size() - limit);
        return new ArrayList<ChatMessage>(messages.subList(from, messages.size()));
    }

    @Override
    public synchronized void append(String conversationId, ChatMessage message) throws Exception {
        append(conversationId, java.util.UUID.randomUUID().toString(), message);
    }

    @Override
    public synchronized void append(String conversationId, String eventId, ChatMessage message) throws Exception {
        if (!exists(conversationId)) throw new IllegalArgumentException("unknown or deleted conversation: " + conversationId);
        String eventType = switch (message.role()) {
            case USER -> SessionEventTypes.USER_MESSAGE;
            case ASSISTANT -> SessionEventTypes.ASSISTANT_MESSAGE;
            case TOOL -> SessionEventTypes.TOOL_MESSAGE;
            case SYSTEM -> null;
        };
        ConversationInfo beforeMessage = projectedInfo(conversationId);
        if (message.role() == ChatMessage.Role.USER && message.content() != null && !message.content().isBlank()
                && beforeMessage != null && beforeMessage.messageCount() == 0 && "新会话".equals(beforeMessage.title())) {
            String title = message.content().trim();
            rename(conversationId, title.length() > 120 ? title.substring(0, 120) : title);
        }
        if (eventType != null) {
            int before = eventLog.read(conversationId).size();
            eventLog.append(conversationId, eventId, eventType, SessionEventCodec.message(objectMapper, message));
            if (eventLog.read(conversationId).size() == before) return;
        }
        if (eventType == null) return;
        ConversationInfo current = infos.get(key(conversationId));
        infos.put(key(conversationId), new ConversationInfo(current.id(), current.title(), current.messageCount() + 1,
                current.createdAt(), Instant.now(), current.workspaceId(), current.ownerUserId(), current.visibility()));
    }

    @Override
    public boolean exists(String conversationId) {
        try { return projectedInfo(conversationId) != null; }
        catch (Exception exception) { throw new IllegalStateException("failed to project conversation", exception); }
    }

    @Override
    public boolean sourceExists(String conversationId) {
        return infos.containsKey(key(conversationId)) && eventLog.activeSession(conversationId);
    }

    @Override
    public synchronized SourceIdentity sourceIdentity(String conversationId) {
        ConversationInfo info = infos.get(key(conversationId));
        if (info == null) return null;
        String generation = eventLog.sessionGeneration(conversationId);
        return generation == null ? null
                : new SourceIdentity(info.workspaceId(), generation, info.ownerUserId(), info.visibility());
    }

    @Override
    public synchronized String fork(String conversationId, String title) throws Exception {
        return fork(conversationId, title, sourceIdentity(conversationId));
    }

    @Override
    public synchronized String fork(String conversationId, String title, SourceIdentity expected) {
        if (expected == null || !expected.equals(sourceIdentity(conversationId)))
            throw new IllegalStateException("conversation changed during fork; retry");
        String target = UUID.randomUUID().toString();
        String normalizedTitle = title == null || title.trim().isEmpty() ? "New conversation" : title.trim();
        Instant now = Instant.now();
        eventLog.fork(conversationId, target, normalizedTitle, expected.generation(), messages -> {
            var info = new ConversationInfo(target, normalizedTitle, messages, now, now,
                    expected.workspaceId(), expected.ownerUserId(), expected.visibility());
            if (infos.putIfAbsent(key(target), info) != null)
                throw new IllegalStateException("fork ID already in use");
        });
        return target;
    }

    @Override
    public synchronized ForkedAtMessage forkBeforeUserMessage(String conversationId, String title, String eventId,
                                                              SourceIdentity expected) {
        if (expected == null || !expected.equals(sourceIdentity(conversationId)))
            throw new IllegalStateException("conversation changed during fork; retry");
        String target = UUID.randomUUID().toString();
        String normalizedTitle = title == null || title.trim().isEmpty() ? "New conversation" : title.trim();
        Instant now = Instant.now();
        ChatMessage question = eventLog.forkBeforeUserMessage(conversationId, target, normalizedTitle,
                expected.generation(), eventId, messages -> {
                    var info = new ConversationInfo(target, normalizedTitle, messages, now, now,
                            expected.workspaceId(), expected.ownerUserId(), expected.visibility());
                    if (infos.putIfAbsent(key(target), info) != null)
                        throw new IllegalStateException("fork ID already in use");
                });
        return new ForkedAtMessage(target, question);
    }

    @Override
    public synchronized RetryBranch createRetryBranch(String conversationId, String title, String eventId,
                                                       SourceIdentity expected, String target, String targetQuestionEventId) {
        if (expected == null || !expected.equals(sourceIdentity(conversationId)))
            throw new IllegalStateException("conversation changed during retry; retry the request");
        if (infos.containsKey(key(target))) {
            var existing = retryVersions(conversationId, eventId).stream()
                    .filter(version -> target.equals(version.conversationId())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("retry target is unavailable"));
            if (!existing.questionEventId().equals(targetQuestionEventId))
                throw new IllegalStateException("retry target message is unavailable");
            var question = eventLog.read(target).stream().filter(event -> existing.questionEventId().equals(event.id())
                    && SessionEventTypes.USER_MESSAGE.equals(event.type())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("retry target message is unavailable"));
            if (sourceIdentity(target) == null) throw new IllegalStateException("retry target is unavailable");
            return new RetryBranch(target, existing.questionEventId(), SessionEventCodec.readMessage(question.payload()));
        }
        String normalizedTitle = title == null || title.trim().isEmpty() ? "Retry" : title.trim();
        Instant now = Instant.now();
        var result = eventLog.forkForRetry(conversationId, target, normalizedTitle, expected.generation(), eventId, targetQuestionEventId,
                staged -> {
                    var origin = staged.origin();
                    var group = new RetryGroup(io.github.git13166956007.aster.security.TenantContext.get(),
                            origin.conversationId(), origin.eventId());
                    var versions = new ArrayList<>(retryGroups.getOrDefault(group, List.of()));
                    var original = new RetryVersion(origin.conversationId(), origin.eventId());
                    var source = new RetryVersion(conversationId, eventId);
                    var branch = new RetryVersion(target, staged.questionEventId());
                    if (!versions.contains(original)) versions.add(original);
                    if (!versions.contains(source)) versions.add(source);
                    if (!versions.contains(branch)) versions.add(branch);
                    var info = new ConversationInfo(target, normalizedTitle, staged.messageCount(), now, now,
                            expected.workspaceId(), expected.ownerUserId(), expected.visibility());
                    if (infos.putIfAbsent(key(target), info) != null) throw new IllegalStateException("fork ID already in use");
                    retryGroups.put(group, List.copyOf(versions));
                });
        return new RetryBranch(target, result.questionEventId(), result.question());
    }

    @Override
    public synchronized List<RetryVersion> retryVersions(String conversationId, String eventId) {
        if (sourceIdentity(conversationId) == null) throw new IllegalArgumentException("unknown conversation");
        var anchor = eventLog.read(conversationId).stream()
                .filter(event -> event.id().equals(eventId) && SessionEventTypes.USER_MESSAGE.equals(event.type()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("unknown user message"));
        var origin = SessionEventCodec.messageOrigin(anchor.payload(), conversationId, eventId);
        var group = new RetryGroup(io.github.git13166956007.aster.security.TenantContext.get(),
                origin.conversationId(), origin.eventId());
        return retryGroups.getOrDefault(group, List.of(new RetryVersion(conversationId, eventId)));
    }

    @Override
    public List<ConversationSearchResult> search(String query, int limit) throws Exception {
        if (limit <= 0) return List.of();
        String normalized = query.toLowerCase(java.util.Locale.ROOT);
        List<ConversationSearchResult> result = new ArrayList<ConversationSearchResult>();
        for (ConversationInfo info : list(Integer.MAX_VALUE)) {
            List<ChatMessage> messages = load(info.id(), Integer.MAX_VALUE);
            for (int index = 0; index < messages.size() && result.size() < limit; index++) {
                String content = messages.get(index).content();
                if (content != null && content.toLowerCase(java.util.Locale.ROOT).contains(normalized)) {
                    result.add(new ConversationSearchResult(info.id(), index, messages.get(index).role().value(),
                            content, info.title()));
                }
            }
            if (result.size() >= limit) break;
        }
        return List.copyOf(result);
    }

    @Override
    public ConversationSummary loadSummary(String conversationId) throws Exception {
        if (!infos.containsKey(key(conversationId))) return null;
        return eventLog.latestSummary(conversationId);
    }

    @Override
    public synchronized void saveSummary(String conversationId, ConversationSummary summary) throws Exception {
        if (!exists(conversationId)) throw new IllegalArgumentException("unknown or deleted conversation: " + conversationId);
        eventLog.append(conversationId, SessionEventTypes.SUMMARY_UPDATED,
                objectMapper.createObjectNode().put("content", summary.content())
                        .put("coveredMessageCount", summary.coveredMessageCount()));
    }

    @Override
    public synchronized boolean saveSummaryIfNewer(String conversationId, ConversationSummary summary) throws Exception {
        if (!sourceExists(conversationId)) throw new IllegalArgumentException("unknown or deleted conversation: " + conversationId);
        ConversationSummary current = loadSummary(conversationId);
        if (current != null && current.coveredMessageCount() >= summary.coveredMessageCount()) return false;
        eventLog.append(conversationId, SessionEventTypes.SUMMARY_UPDATED,
                objectMapper.createObjectNode().put("content", summary.content())
                        .put("coveredMessageCount", summary.coveredMessageCount()));
        return true;
    }

    @Override
    public synchronized boolean saveSummaryIfNewer(String conversationId, ConversationSummary summary,
                                                   SourceIdentity expected) throws Exception {
        if (!java.util.Objects.equals(expected, sourceIdentity(conversationId)))
            throw new IllegalStateException("conversation changed during compaction; retry");
        return saveSummaryIfNewer(conversationId, summary);
    }

    private ConversationInfo requireInfo(String conversationId) {
        ConversationInfo info = infos.get(key(conversationId));
        if (info == null) throw new IllegalArgumentException("unknown conversation: " + conversationId);
        try {
            if (SessionEventProjection.project(eventLog.read(conversationId)).deleted()) {
                throw new IllegalStateException("conversation is deleted: " + conversationId);
            }
        } catch (Exception exception) {
            if (exception instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("failed to project conversation", exception);
        }
        return info;
    }

    private ConversationInfo projectedInfo(String conversationId) throws Exception {
        ConversationInfo fallback = infos.get(key(conversationId));
        if (fallback == null) return null;
        List<io.github.git13166956007.aster.session.event.SessionEvent> events = eventLog.read(conversationId);
        SessionEventProjection.Snapshot snapshot = SessionEventProjection.project(events);
        if (snapshot.deleted()) return null;
        Instant createdAt = snapshot.createdAt() == null ? fallback.createdAt() : snapshot.createdAt();
        Instant updatedAt = snapshot.updatedAt() == null ? fallback.updatedAt() : snapshot.updatedAt();
        return new ConversationInfo(conversationId, snapshot.title(), snapshot.messages().size(),
                createdAt, updatedAt, fallback.workspaceId(), fallback.ownerUserId(), fallback.visibility());
    }
}
