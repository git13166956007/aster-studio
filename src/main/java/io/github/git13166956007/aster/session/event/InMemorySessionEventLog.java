package io.github.git13166956007.aster.session.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;

public final class InMemorySessionEventLog implements SessionEventLog {
    private record TenantKey(String tenant, String id) { }
    private static TenantKey key(String id) { return new TenantKey(io.github.git13166956007.aster.security.TenantContext.get(), id); }
    private final ConcurrentHashMap<TenantKey, CopyOnWriteArrayList<SessionEvent>> events = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TenantKey, SessionEvent> byId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TenantKey, CopyOnWriteArrayList<Consumer<SessionEvent>>> subscribers = new ConcurrentHashMap<>();

    @Override
    public SessionEvent append(String sessionId, String type, JsonNode payload) {
        return append(sessionId, java.util.UUID.randomUUID().toString(), type, payload);
    }

    @Override
    public SessionEvent append(String sessionId, String eventId, String type, JsonNode payload) {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("event ID must not be blank");
        TenantKey streamKey = key(sessionId);
        TenantKey eventKey = key(eventId);
        CopyOnWriteArrayList<SessionEvent> stream = events.computeIfAbsent(streamKey,
                ignored -> new CopyOnWriteArrayList<SessionEvent>());
        SessionEvent event;
        boolean appended = false;
        synchronized (byId) {
            event = byId.get(eventKey);
            if (event != null) {
                verifyIdempotent(event, sessionId, type, payload);
            } else {
                synchronized (stream) {
                    event = new SessionEvent(eventId, sessionId, stream.size() + 1,
                            Instant.now(), type, payload);
                    stream.add(event);
                    byId.put(eventKey, event);
                    appended = true;
                }
            }
        }
        if (!appended) return event;
        for (Consumer<SessionEvent> consumer : subscribers.getOrDefault(streamKey,
                new CopyOnWriteArrayList<Consumer<SessionEvent>>())) {
            try {
                consumer.accept(event);
            } catch (Exception ignored) {
                // Subscribers are observers; a broken observer must not turn a committed append into a failure.
            }
        }
        return event;
    }

    private static void verifyIdempotent(SessionEvent existing, String sessionId, String type, JsonNode payload) {
        if (!existing.sessionId().equals(sessionId) || !existing.type().equals(type)
                || !existing.payload().equals(payload)) {
            throw new IllegalArgumentException("event ID was already used with different content: " + existing.id());
        }
    }

    @Override
    public List<SessionEvent> read(String sessionId) {
        return List.copyOf(new ArrayList<SessionEvent>(events.getOrDefault(key(sessionId),
                new CopyOnWriteArrayList<SessionEvent>())));
    }

    @Override
    public long lastSequence(String sessionId) {
        var stream = events.get(key(sessionId));
        if (stream == null || stream.isEmpty()) return 0;
        return stream.get(stream.size() - 1).sequence();
    }

    /** Checks lifecycle events without copying or decoding message payloads. */
    public boolean activeSession(String sessionId) {
        return sessionGeneration(sessionId) != null;
    }

    public String sessionGeneration(String sessionId) {
        var stream = events.get(key(sessionId));
        if (stream == null) return null;
        String generation = null;
        boolean deleted = false;
        for (SessionEvent event : stream) {
            if (generation == null) generation = event.id();
            if (SessionEventTypes.CREATED.equals(event.type())) { generation = event.id(); deleted = false; }
            else if (SessionEventTypes.DELETED.equals(event.type())) deleted = true;
        }
        return deleted ? null : generation;
    }

    /** Stages the fork before publishing either its stream or conversation record. */
    public void fork(String sourceId, String targetId, String title, String expectedGeneration,
                     java.util.function.IntConsumer publishConversation) {
        forkAt(sourceId, targetId, title, expectedGeneration, null, false, null,
                result -> publishConversation.accept(result.messageCount()));
    }

    public record ForkResult(io.github.git13166956007.aster.agent.ChatMessage question,
                             String questionEventId, SessionEventCodec.MessageOrigin origin, int messageCount) { }

    /** An anchored fork publishes nothing unless the anchor is a user event in the current lifecycle. */
    public io.github.git13166956007.aster.agent.ChatMessage forkBeforeUserMessage(
            String sourceId, String targetId, String title, String expectedGeneration, String eventId,
            java.util.function.IntConsumer publishConversation) {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        return forkAt(sourceId, targetId, title, expectedGeneration, eventId, false, null,
                result -> publishConversation.accept(result.messageCount())).question();
    }

    public ForkResult forkForRetry(String sourceId, String targetId, String title, String expectedGeneration,
                                   String eventId, String targetQuestionEventId,
                                   java.util.function.Consumer<ForkResult> publishConversation) {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        return forkAt(sourceId, targetId, title, expectedGeneration, eventId, true, targetQuestionEventId, publishConversation);
    }

    private ForkResult forkAt(
            String sourceId, String targetId, String title, String expectedGeneration, String beforeEventId,
            boolean includeQuestion, String targetQuestionEventId,
            java.util.function.Consumer<ForkResult> publishConversation) {
        TenantKey sourceKey = key(sourceId);
        TenantKey targetKey = key(targetId);
        synchronized (byId) {
            var source = events.get(sourceKey);
            if (source == null || events.containsKey(targetKey))
                throw new IllegalStateException("source unavailable or fork ID already in use");
            int start = -1;
            boolean deleted = false;
            for (int i = 0; i < source.size(); i++) {
                SessionEvent event = source.get(i);
                if (SessionEventTypes.CREATED.equals(event.type())) { start = i; deleted = false; }
                else if (SessionEventTypes.DELETED.equals(event.type())) deleted = true;
            }
            if (start < 0 || deleted || !source.get(start).id().equals(expectedGeneration))
                throw new IllegalStateException("conversation changed during fork; retry");
            int end = source.size();
            io.github.git13166956007.aster.agent.ChatMessage question = null;
            SessionEventCodec.MessageOrigin origin = null;
            if (beforeEventId != null) {
                end = -1;
                for (int i = start + 1; i < source.size(); i++) {
                    if (beforeEventId.equals(source.get(i).id())) { end = i; break; }
                }
                if (end < 0 || !SessionEventTypes.USER_MESSAGE.equals(source.get(end).type()))
                    throw new IllegalArgumentException("unknown user message");
                question = SessionEventCodec.readMessage(source.get(end).payload());
                origin = SessionEventCodec.messageOrigin(source.get(end).payload(), sourceId, beforeEventId);
            }
            var staged = new ArrayList<SessionEvent>();
            var generated = new java.util.HashSet<TenantKey>();
            var createdPayload = new tools.jackson.databind.ObjectMapper().createObjectNode().put("title", title);
            staged.add(forkEvent(targetId, SessionEventTypes.CREATED, createdPayload, 1, generated));
            int messages = 0;
            for (int i = start + 1; i < end; i++) {
                SessionEvent event = source.get(i);
                if (SessionEventTypes.CREATED.equals(event.type()) || SessionEventTypes.DELETED.equals(event.type()))
                    throw new IllegalStateException("source lifecycle changed during fork");
                if (SessionEventTypes.RENAMED.equals(event.type())) continue;
                if (beforeEventId != null && SessionEventTypes.SUMMARY_UPDATED.equals(event.type())
                        && event.payload().path("coveredMessageCount").asInt(0) > messages)
                    throw new IllegalStateException("summary exceeds the anchored history");
                JsonNode payload = event.payload();
                if (includeQuestion && SessionEventTypes.USER_MESSAGE.equals(event.type()))
                    payload = SessionEventCodec.copyWithMessageOrigin(payload,
                            SessionEventCodec.messageOrigin(payload, sourceId, event.id()));
                staged.add(forkEvent(targetId, event.type(), payload, staged.size() + 1L, generated));
                if (SessionEventTypes.USER_MESSAGE.equals(event.type())
                        || SessionEventTypes.ASSISTANT_MESSAGE.equals(event.type())
                        || SessionEventTypes.TOOL_MESSAGE.equals(event.type())) messages++;
            }
            String questionEventId = null;
            if (includeQuestion) {
                if (targetQuestionEventId == null || targetQuestionEventId.isBlank()
                        || byId.containsKey(key(targetQuestionEventId)) || !generated.add(key(targetQuestionEventId)))
                    throw new IllegalStateException("retry target message ID is unavailable");
                var event = new SessionEvent(targetQuestionEventId, targetId, staged.size() + 1L, Instant.now(),
                        SessionEventTypes.USER_MESSAGE, SessionEventCodec.copyWithMessageOrigin(source.get(end).payload(), origin));
                staged.add(event);
                questionEventId = event.id();
                messages++;
            }
            var result = new ForkResult(question, questionEventId, origin, messages);
            var target = new CopyOnWriteArrayList<>(staged);
            try {
                if (events.putIfAbsent(targetKey, target) != null)
                    throw new IllegalStateException("fork ID already in use");
                for (SessionEvent event : staged) byId.put(key(event.id()), event);
                publishConversation.accept(result);
            } catch (RuntimeException exception) {
                events.remove(targetKey, target);
                for (SessionEvent event : staged) byId.remove(key(event.id()), event);
                throw exception;
            }
            return result;
        }
    }

    private SessionEvent forkEvent(String targetId, String type, JsonNode payload, long sequence,
                                   java.util.Set<TenantKey> generated) {
        String id;
        TenantKey eventKey;
        do {
            id = java.util.UUID.randomUUID().toString();
            eventKey = key(id);
        } while (byId.containsKey(eventKey) || !generated.add(eventKey));
        return new SessionEvent(id, targetId, sequence, Instant.now(), type, payload);
    }

    /** Projects only summary events without copying the entire event stream. */
    public io.github.git13166956007.aster.context.ConversationSummary latestSummary(String sessionId) {
        var stream = events.get(key(sessionId));
        if (stream == null) return null;
        io.github.git13166956007.aster.context.ConversationSummary summary = null;
        boolean deleted = false;
        for (SessionEvent event : stream) {
            if (SessionEventTypes.CREATED.equals(event.type())) { summary = null; deleted = false; }
            else if (SessionEventTypes.DELETED.equals(event.type())) { summary = null; deleted = true; }
            else if (!deleted && SessionEventTypes.SUMMARY_UPDATED.equals(event.type())) {
                var payload = event.payload();
                int count = payload.path("coveredMessageCount").asInt(0);
                if (summary == null || count >= summary.coveredMessageCount())
                    summary = new io.github.git13166956007.aster.context.ConversationSummary(
                            payload.path("content").asString(""), count);
            }
        }
        return summary;
    }

    @Override
    public SessionEventPage read(String sessionId, long afterSequence, int limit) {
        if (sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("session ID is required");
        if (afterSequence < 0) throw new IllegalArgumentException("session event sequence must not be negative");
        if (limit <= 0) throw new IllegalArgumentException("session event page size must be positive");
        List<SessionEvent> page = new ArrayList<>(Math.min(limit, 1024));
        long next = afterSequence;
        boolean hasMore = false;
        var stream = events.get(key(sessionId));
        if (stream != null) {
            // Sequences are assigned as stream.size()+1 and entries are never removed.
            // The iterator captures the backing-array snapshot without copying the prefix.
            int start = (int) Math.min(afterSequence, stream.size());
            var iterator = stream.listIterator(start);
            while (iterator.hasNext()) {
                SessionEvent event = iterator.next();
                if (page.size() == limit) { hasMore = true; break; }
                page.add(event);
                next = event.sequence();
            }
        }
        return new SessionEventPage(List.copyOf(page), next, hasMore);
    }

    @Override
    public Registration subscribe(String sessionId, Consumer<SessionEvent> consumer) {
        TenantKey streamKey = key(sessionId);
        CopyOnWriteArrayList<Consumer<SessionEvent>> values = subscribers.computeIfAbsent(streamKey,
                ignored -> new CopyOnWriteArrayList<Consumer<SessionEvent>>());
        values.add(consumer);
        return () -> {
            values.remove(consumer);
            if (values.isEmpty()) subscribers.remove(streamKey, values);
        };
    }
}
