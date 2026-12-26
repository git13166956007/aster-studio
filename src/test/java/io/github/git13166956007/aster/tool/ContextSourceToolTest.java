package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.context.ContextManager;
import io.github.git13166956007.aster.context.InMemoryConversationStore;
import java.util.List;
import org.junit.jupiter.api.Test;

class ContextSourceToolTest {
    @Test
    void sourceScanRejectsAChangedWorkspaceOrLifecycleGeneration() throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();
        var raw = new io.github.git13166956007.aster.session.event.InMemorySessionEventLog();
        raw.append("session", io.github.git13166956007.aster.session.event.SessionEventTypes.CREATED, mapper.createObjectNode());
        raw.append("session", io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE,
                io.github.git13166956007.aster.session.event.SessionEventCodec.message(mapper,
                        io.github.git13166956007.aster.agent.ChatMessage.user("secret")));
        var identity = new java.util.concurrent.atomic.AtomicReference<>(
                new io.github.git13166956007.aster.context.ConversationStore.SourceIdentity("workspace-a", "generation-a"));
        io.github.git13166956007.aster.session.event.SessionEventLog changing = new io.github.git13166956007.aster.session.event.SessionEventLog() {
            @Override public io.github.git13166956007.aster.session.event.SessionEvent append(String s, String e, String t, tools.jackson.databind.JsonNode p) throws Exception { return raw.append(s, e, t, p); }
            @Override public java.util.List<io.github.git13166956007.aster.session.event.SessionEvent> read(String s) { return raw.read(s); }
            @Override public long lastSequence(String s) { return raw.lastSequence(s); }
            @Override public io.github.git13166956007.aster.session.event.SessionEventPage read(String s, long after, int limit) {
                var page = raw.read(s, after, limit);
                identity.set(new io.github.git13166956007.aster.context.ConversationStore.SourceIdentity("workspace-b", "generation-b"));
                return page;
            }
        };
        io.github.git13166956007.aster.context.ConversationStore store = new io.github.git13166956007.aster.context.ConversationStore() {
            @Override public SourceIdentity sourceIdentity(String s) { return identity.get(); }
            @Override public io.github.git13166956007.aster.session.event.SessionEventLog eventLog() { return changing; }
            @Override public String open(String s, String t) { return "session"; }
            @Override public java.util.List<io.github.git13166956007.aster.agent.ChatMessage> load(String s, int limit) { return List.of(); }
            @Override public void append(String s, io.github.git13166956007.aster.agent.ChatMessage m) { }
        };
        var context = new ContextManager(store, 20, 1000);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> context.searchSource("session", "secret", 10));
    }
    @Test
    void sourceSearchUsesOriginalUnicodeIndexesAndBoundsSnippets() throws Exception {
        var context = new ContextManager(new InMemoryConversationStore(), 20, 1000);
        String id = context.open(null, "unicode");
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.user("İ".repeat(600) + "Needle" + "y".repeat(900)));
        var results = context.searchSource(id, "needle", 10);
        assertTrue(results.size() == 1);
        assertTrue(((String) results.get(0).get("snippet")).length() <= 406);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> context.searchSource(id, "x".repeat(1001), 10));
    }

    @Test
    void sourceContinuationRejectsAReplacedMessageAtTheSameIndex() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "old");
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.user("original content"));
        String eventId = context.readSourcePage(id, 0, "content", 0, 0, 3).eventId();
        var mapper = new tools.jackson.databind.ObjectMapper();
        store.eventLog().append(id, io.github.git13166956007.aster.session.event.SessionEventTypes.CREATED,
                mapper.createObjectNode());
        store.eventLog().append(id, io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE,
                io.github.git13166956007.aster.session.event.SessionEventCodec.message(mapper,
                        io.github.git13166956007.aster.agent.ChatMessage.user("replacement")));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> context.readSourcePage(id, 0, "content", 0, 3, 3, eventId));
    }
    @Test
    void sourceRejectsOrphanEventsAndIsolatesInMemoryTenants() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        var mapper = new tools.jackson.databind.ObjectMapper();
        try {
            io.github.git13166956007.aster.security.SecurityContext.set(
                    new io.github.git13166956007.aster.security.Principal("alice", "tenant-a", java.util.Set.of("admin")));
            String id = context.open(null, "private");
            context.append(id, io.github.git13166956007.aster.agent.ChatMessage.user("tenant-a-secret"));
            String orphan = java.util.UUID.randomUUID().toString();
            store.eventLog().append(orphan, io.github.git13166956007.aster.session.event.SessionEventTypes.CREATED,
                    mapper.createObjectNode());
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> context.searchSource(orphan, "secret", 10));
            io.github.git13166956007.aster.security.SecurityContext.set(
                    new io.github.git13166956007.aster.security.Principal("bob", "tenant-b", java.util.Set.of("admin")));
            assertFalse(store.exists(id));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> context.searchSource(id, "tenant-a-secret", 10));
            assertTrue(store.load(id, 10).isEmpty());
            store.open(id, "tenant-b");
            store.append(id, io.github.git13166956007.aster.agent.ChatMessage.user("tenant-b-only"));
            assertTrue(context.searchSource(id, "tenant-b-only", 10).size() == 1);
            io.github.git13166956007.aster.security.SecurityContext.set(
                    new io.github.git13166956007.aster.security.Principal("alice", "tenant-a", java.util.Set.of("admin")));
            assertTrue(context.searchSource(id, "tenant-a-secret", 10).size() == 1);
            assertTrue(context.searchSource(id, "tenant-b-only", 10).isEmpty());
        } finally { io.github.git13166956007.aster.security.SecurityContext.clear(); }
    }
    @Test
    void sourceSearchAndReadUseBoundedEventPagesAndASequenceSnapshot() throws Exception {
        var raw = new io.github.git13166956007.aster.session.event.InMemorySessionEventLog();
        var mapper = new tools.jackson.databind.ObjectMapper();
        String id = "paged-session";
        raw.append(id, io.github.git13166956007.aster.session.event.SessionEventTypes.CREATED, mapper.createObjectNode());
        for (int i = 0; i < 40; i++) raw.append(id,
                io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE,
                io.github.git13166956007.aster.session.event.SessionEventCodec.message(mapper,
                        io.github.git13166956007.aster.agent.ChatMessage.user("message " + i)));
        var assistant = io.github.git13166956007.aster.agent.ChatMessage.assistant(null,
                java.util.List.of(new io.github.git13166956007.aster.agent.ToolCall("call", "read",
                        mapper.createObjectNode().put("path", "needle"))));
        raw.append(id, io.github.git13166956007.aster.session.event.SessionEventTypes.ASSISTANT_MESSAGE,
                io.github.git13166956007.aster.session.event.SessionEventCodec.message(mapper, assistant));
        raw.append(id, io.github.git13166956007.aster.session.event.SessionEventTypes.TOOL_MESSAGE,
                io.github.git13166956007.aster.session.event.SessionEventCodec.message(mapper,
                        io.github.git13166956007.aster.agent.ChatMessage.tool("call", "tool-result")));
        var pages = new java.util.concurrent.atomic.AtomicInteger();
        var injected = new java.util.concurrent.atomic.AtomicBoolean();
        io.github.git13166956007.aster.session.event.SessionEventLog bounded = new io.github.git13166956007.aster.session.event.SessionEventLog() {
            @Override public io.github.git13166956007.aster.session.event.SessionEvent append(String s, String e, String t, tools.jackson.databind.JsonNode p) throws Exception { return raw.append(s, e, t, p); }
            @Override public java.util.List<io.github.git13166956007.aster.session.event.SessionEvent> read(String s) { throw new AssertionError("unbounded event read"); }
            @Override public long lastSequence(String s) { return raw.lastSequence(s); }
            @Override public io.github.git13166956007.aster.session.event.SessionEventPage read(String s, long after, int limit) throws Exception {
                assertTrue(limit <= 16);
                pages.incrementAndGet();
                if (injected.compareAndSet(false, true)) raw.append(id,
                        io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE,
                        io.github.git13166956007.aster.session.event.SessionEventCodec.message(mapper,
                                io.github.git13166956007.aster.agent.ChatMessage.user("new-snapshot-only")));
                return raw.read(s, after, limit);
            }
        };
        io.github.git13166956007.aster.context.ConversationStore store = new io.github.git13166956007.aster.context.ConversationStore() {
            @Override public io.github.git13166956007.aster.session.event.SessionEventLog eventLog() { return bounded; }
            @Override public String open(String s, String t) { return id; }
            @Override public boolean sourceExists(String s) { return id.equals(s); }
            @Override public SourceIdentity sourceIdentity(String s) { return id.equals(s) ? new SourceIdentity(null, "test-generation") : null; }
            @Override public java.util.List<io.github.git13166956007.aster.agent.ChatMessage> load(String s, int limit) { throw new AssertionError("unbounded conversation read"); }
            @Override public void append(String s, io.github.git13166956007.aster.agent.ChatMessage m) { throw new UnsupportedOperationException(); }
        };
        var context = new ContextManager(store, 20, 1000);
        assertTrue(context.searchSource(id, "new-snapshot-only", 10).isEmpty());
        assertTrue(pages.get() >= 3);
        assertTrue(context.searchSource(id, "needle", 10).stream().anyMatch(m -> Integer.valueOf(40).equals(m.get("messageIndex"))));
        assertTrue(context.readSourcePage(id, 40, "content", 0, 0, 20).relatedMessageIndexes().contains(41));
        assertTrue(context.readSourcePage(id, 41, "content", 0, 0, 20).relatedMessageIndexes().contains(40));
        assertTrue(context.searchSource(id, "new-snapshot-only", 10).size() == 1);
        var window = context.window(id);
        assertTrue(window.truncated());
        assertTrue(window.messages().size() <= 20);
    }
    @Test
    void searchFindsToolArgumentsAndProvidesAReadableLocation() throws Exception {
        var context = new ContextManager(new InMemoryConversationStore(), 20, 1000);
        String id = context.open(null, "tool arguments");
        var mapper = new tools.jackson.databind.ObjectMapper();
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.assistant(null,
                java.util.List.of(new io.github.git13166956007.aster.agent.ToolCall(
                        "call-1", "read", mapper.createObjectNode().put("path", "unique-file.txt")))));
        var results = context.searchSource(id, "unique-file", 10);
        assertTrue(results.stream().anyMatch(result -> "toolArguments".equals(result.get("field"))
                && Integer.valueOf(0).equals(result.get("callIndex"))), results.toString());
        assertTrue(context.readSourcePage(id, 0, "toolArguments", 0, 0, 1000).content().contains("unique-file"));
    }
    @Test
    void sourceWindowExpandsIncompleteToolCallEdges() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "tool source");
        var mapper = new tools.jackson.databind.ObjectMapper();
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.assistant(null,
                java.util.List.of(new io.github.git13166956007.aster.agent.ToolCall(
                        "call-1", "read", mapper.createObjectNode()))));
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.tool("call-1", "result"));
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.user("continue"));

        var window = context.readSourceWindow(id, 1, 0, 0,
                io.github.git13166956007.aster.model.ModelTokenizer.approximate());

        assertTrue(window.messages().size() >= 2);
        assertFalse(window.messages().stream().anyMatch(message ->
                message.role() == io.github.git13166956007.aster.agent.ChatMessage.Role.TOOL)
                && window.messages().stream().noneMatch(message -> !message.toolCalls().isEmpty()));
    }

    @Test
    void longToolResultCanBeReadInBoundedPagesWithItsCallAssociation() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "long source");
        var mapper = new tools.jackson.databind.ObjectMapper();
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.assistant(null,
                java.util.List.of(new io.github.git13166956007.aster.agent.ToolCall(
                        "call-1", "read", mapper.createObjectNode()))));
        String source = "测试😀".repeat(4000);
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.tool("call-1", source));
        StringBuilder rebuilt = new StringBuilder();
        int offset = 0;
        do {
            var page = context.readSourcePage(id, 1, "content", 0, offset, 999);
            assertTrue(page.content().length() <= 1000);
            assertTrue(page.relatedMessageIndexes().contains(0));
            rebuilt.append(page.content());
            offset = page.nextOffset();
        } while (offset < source.length());
        org.junit.jupiter.api.Assertions.assertEquals(source, rebuilt.toString());
    }

    @Test
    void compactionSplitsAnOversizedMessageBeforeCallingTheModel() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "long source");
        context.append(id, io.github.git13166956007.aster.agent.ChatMessage.user("长文本".repeat(2000)));
        java.util.List<Integer> requestSizes = new java.util.ArrayList<>();
        io.github.git13166956007.aster.agent.ChatModel model = (messages, tools) -> {
            requestSizes.add(messages.get(messages.size() - 1).content()
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            return new io.github.git13166956007.aster.agent.ModelResponse("handoff", java.util.List.of(), "stop");
        };
        assertTrue(context.compact(id, model, null, null, 1000));
        assertTrue(requestSizes.size() > 1);
        assertTrue(requestSizes.stream().allMatch(size -> size <= 333));
    }
}
