package io.github.git13166956007.aster.context;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.agent.ToolCall;
import io.github.git13166956007.aster.model.ModelTokenizer;
import io.github.git13166956007.aster.session.event.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class CompactionPagingTest {
    @Test
    void manualCompactionWorksBelowAutomaticThresholdAndDoesNotRepeatCoveredMessages() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "test");
        context.append(id, ChatMessage.user("short message"));
        AtomicInteger calls = new AtomicInteger();
        io.github.git13166956007.aster.agent.ChatModel model = (messages, tools) -> {
            calls.incrementAndGet();
            return new ModelResponse("summary", List.of(), "stop");
        };
        assertFalse(context.compact(id, model, null, null, 1000, ModelTokenizer.approximate()));
        assertTrue(context.compact(id, model, null, null, 1000, ModelTokenizer.approximate(), true));
        assertEquals(1, store.loadSummary(id).coveredMessageCount());
        assertEquals("short message", store.load(id, 10).get(0).content());
        assertFalse(context.compact(id, model, null, null, 1000, ModelTokenizer.approximate(), true));
        assertEquals(1, calls.get());
    }
    @Test
    void compactsFixedSnapshotInPagesWithBoundedRequestsAndSummary() throws Exception {
        var raw = new InMemorySessionEventLog();
        var mapper = new ObjectMapper();
        String id = "paged-compact";
        raw.append(id, SessionEventTypes.CREATED, mapper.createObjectNode());
        for (int i = 0; i < 40; i++) raw.append(id, SessionEventTypes.USER_MESSAGE,
                SessionEventCodec.message(mapper, ChatMessage.user("message " + i + " " + "x".repeat(30))));
        AtomicInteger reads = new AtomicInteger();
        SessionEventLog log = new SessionEventLog() {
            public SessionEvent append(String s, String e, String t, tools.jackson.databind.JsonNode p) { return raw.append(s, e, t, p); }
            public List<SessionEvent> read(String s) { throw new AssertionError("full event read"); }
            public long lastSequence(String s) { return raw.lastSequence(s); }
            public SessionEventPage read(String s, long after, int limit) {
                assertTrue(limit <= 16);
                reads.incrementAndGet();
                return raw.read(s, after, limit);
            }
        };
        AtomicReference<ConversationSummary> saved = new AtomicReference<>();
        ConversationStore store = new ConversationStore() {
            public SessionEventLog eventLog() { return log; }
            public SourceIdentity sourceIdentity(String s) { return new SourceIdentity("ws", "generation"); }
            public String open(String s, String t) { return id; }
            public List<ChatMessage> load(String s, int limit) { throw new AssertionError("full conversation read"); }
            public void append(String s, ChatMessage m) { throw new AssertionError("unexpected append"); }
            public boolean saveSummaryIfNewer(String s, ConversationSummary value, SourceIdentity expected) {
                assertEquals(sourceIdentity(s), expected);
                saved.set(value);
                return true;
            }
        };
        var context = new ContextManager(store, 20, 200);
        var tokenizer = ModelTokenizer.approximate();
        var added = new AtomicBoolean();
        StringBuilder observed = new StringBuilder();
        assertTrue(context.compact(id, (messages, tools) -> {
            assertTrue(tokenizer.count(messages) <= 200);
            observed.append(messages.get(1).content());
            if (added.compareAndSet(false, true)) raw.append(id, SessionEventTypes.USER_MESSAGE,
                    SessionEventCodec.message(mapper, ChatMessage.user("after-snapshot")));
            return new ModelResponse("handoff".repeat(5000), List.of(), "stop");
        }, null, null, 200, tokenizer));
        assertEquals(40, saved.get().coveredMessageCount());
        assertFalse(observed.toString().contains("after-snapshot"));
        assertTrue(tokenizer.count(ChatMessage.system(saved.get().content())) <= 100);
        assertTrue(saved.get().content().length() <= 1600);
        assertTrue(reads.get() >= 6);
    }

    @Test
    void rejectsTooSmallFullPromptAndWorkspaceChange() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 10, 1000);
        String id = context.open(null, "test");
        context.append(id, ChatMessage.user("long text ".repeat(500)));
        AtomicInteger calls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> context.compact(id, (messages, tools) -> {
            calls.incrementAndGet();
            return new ModelResponse("ok", List.of(), "stop");
        }, null, null, 1));
        assertEquals(0, calls.get());
        AtomicBoolean changed = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> context.compact(id, (messages, tools) -> {
            if (changed.compareAndSet(false, true)) store.bindWorkspace(id, "changed");
            return new ModelResponse("ok", List.of(), "stop");
        }, null, null));
        assertNull(store.loadSummary(id));
    }

    @Test
    void refusesIncompleteToolGroupEvenAtPageBoundary() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 30, 200);
        String id = context.open(null, "test");
        // CREATED + 14 user messages + assistant = 16 events; the response is on the next page.
        for (int i = 0; i < 14; i++) context.append(id, ChatMessage.user("history ".repeat(20)));
        context.append(id, ChatMessage.assistant(null,
                List.of(new ToolCall("call-1", "lookup", new ObjectMapper().createObjectNode()))));
        AtomicInteger calls = new AtomicInteger();
        io.github.git13166956007.aster.agent.ChatModel model = (messages, tools) -> {
            calls.incrementAndGet();
            return new ModelResponse("summary", List.of(), "stop");
        };

        assertThrows(IllegalStateException.class, () -> context.compact(id, model, null, null));
        assertEquals(0, calls.get());
        assertNull(store.loadSummary(id));

        context.append(id, ChatMessage.tool("call-1", "important tool result"));
        assertTrue(context.window(id).messages().stream().anyMatch(message ->
                "important tool result".equals(message.content())));
        assertTrue(context.compact(id, model, null, null));
        assertEquals(16, store.loadSummary(id).coveredMessageCount());
    }
}
