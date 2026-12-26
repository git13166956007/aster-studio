package io.github.git13166956007.aster.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.agent.ToolCall;
import io.github.git13166956007.aster.model.ModelTokenizer;
import java.util.concurrent.atomic.AtomicReference;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class InMemoryConversationStoreTest {
    @Test
    void retryVersionsRemainAssociatedAcrossRepeatedBranches() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "source");
        store.append(id, "first-user", ChatMessage.user("earlier question"));
        store.append(id, "first-answer", ChatMessage.assistant("earlier answer", List.of()));
        store.append(id, "anchor-user", ChatMessage.user("retry question"));
        store.append(id, "old-answer", ChatMessage.assistant("old answer", List.of()));
        store.append(id, "later-user", ChatMessage.user("later question"));

        var first = context.createRetryBranch(id, "anchor-user");
        assertEquals(List.of("earlier question", "earlier answer", "retry question"),
                store.replay(first.conversationId()).stream().map(ChatMessage::content).toList());
        assertEquals(List.of("earlier question", "earlier answer"),
                context.windowBeforeUserMessage(first.conversationId(), first.questionEventId(), 1000, null)
                        .messages().stream().map(ChatMessage::content).toList());
        store.append(first.conversationId(), ChatMessage.assistant("new answer", List.of()));
        var second = context.createRetryBranch(first.conversationId(), first.questionEventId());
        assertEquals(List.of("earlier question", "earlier answer", "retry question"),
                store.replay(second.conversationId()).stream().map(ChatMessage::content).toList());
        var versions = context.retryVersions(id, "anchor-user");
        assertEquals(3, versions.size());
        assertTrue(versions.contains(new ConversationStore.RetryVersion(id, "anchor-user")));
        assertTrue(versions.contains(new ConversationStore.RetryVersion(first.conversationId(), first.questionEventId())));
        assertTrue(versions.contains(new ConversationStore.RetryVersion(second.conversationId(), second.questionEventId())));
        assertEquals(versions, context.retryVersions(first.conversationId(), first.questionEventId()));
        assertEquals(5, store.replay(id).size());
        String requestId = java.util.UUID.randomUUID().toString();
        var once = context.createRetryBranch(id, "anchor-user", requestId);
        var duplicate = context.createRetryBranch(id, "anchor-user", requestId);
        assertEquals(once.conversationId(), duplicate.conversationId());
        assertEquals(once.questionEventId(), duplicate.questionEventId());
        assertTrue(store.delete(id));
        var remaining = context.retryVersions(first.conversationId(), first.questionEventId());
        assertEquals(3, remaining.size());
        assertTrue(remaining.stream().noneMatch(version -> version.conversationId().equals(id)));
    }

    @Test
    void anchoredForkCopiesOnlyHistoryBeforeTheSelectedUserMessage() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "source");
        store.append(id, "first-user", ChatMessage.user("earlier question"));
        store.append(id, "first-assistant", ChatMessage.assistant("earlier answer", List.of()));
        store.saveSummary(id, new ConversationSummary("earlier summary", 2));
        store.append(id, "retry-anchor", ChatMessage.user("question to retry"));
        store.append(id, "old-answer", ChatMessage.assistant("old answer", List.of()));
        store.append(id, "later-user", ChatMessage.user("later question"));
        store.saveSummary(id, new ConversationSummary("summary containing future messages", 5));

        var fork = context.forkBeforeUserMessage(id, "retry-anchor", "retry");

        assertEquals("question to retry", fork.question().content());
        assertEquals(List.of("earlier question", "earlier answer"), store.replay(fork.conversationId()).stream()
                .map(ChatMessage::content).toList());
        assertEquals(new ConversationSummary("earlier summary", 2), store.loadSummary(fork.conversationId()));
        assertEquals(5, store.replay(id).size());
        assertEquals(new ConversationSummary("summary containing future messages", 5), store.loadSummary(id));
    }

    @Test
    void anchoredForkRejectsNonUserOrForeignEventsWithoutPublishingAConversation() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "source");
        String other = context.open(null, "other");
        store.append(id, "source-user", ChatMessage.user("question"));
        store.append(id, "source-assistant", ChatMessage.assistant("answer", List.of()));
        store.append(other, "other-user", ChatMessage.user("other question"));
        int count = store.list(100).size();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> context.forkBeforeUserMessage(id, "source-assistant", "retry"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> context.forkBeforeUserMessage(id, "other-user", "retry"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> context.forkBeforeUserMessage(id, "missing", "retry"));
        assertEquals(count, store.list(100).size());
    }

    @Test
    void windowDoesNotSkipMessagesWhenSummaryIsNotIncludedAndRejectsOversizeInput() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 30);
        String id = context.open(null, "budget");
        context.append(id, ChatMessage.user("first"));
        context.append(id, ChatMessage.user("second"));
        store.saveSummary(id, new ConversationSummary("x".repeat(100), 2));
        ModelTokenizer exact = message -> message.content() == null ? 0 : message.content().length();
        assertEquals(List.of("first", "second"), context.window(id, 30, exact).messages().stream()
                .map(ChatMessage::content).toList());
        context.append(id, ChatMessage.user("x".repeat(31)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> context.window(id, 30, exact));
    }
    @Test
    void keepsOnlyTheNewestHistoryWindow() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "test");
        store.append(id, ChatMessage.user("one"));
        store.append(id, ChatMessage.assistant("two", List.of()));
        store.append(id, ChatMessage.user("three"));

        assertEquals(List.of("two", "three"),
                store.load(id, 2).stream().map(ChatMessage::content).toList());
    }

    @Test
    void doesNotCountSystemMessagesAsConversationMessages() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "system");
        store.append(id, ChatMessage.system("internal context"));
        assertEquals(0, store.list(10).get(0).messageCount());
        assertEquals(List.of(), store.load(id, 10));
    }

    @Test
    void retainsAssistantToolCallsAndToolResultsAsConversationMessages() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "tool history");
        ObjectMapper mapper = new ObjectMapper();
        store.append(id, ChatMessage.assistant(null,
                List.of(new ToolCall("call-1", "demo_echo", mapper.createObjectNode().put("value", "hello")))));
        store.append(id, ChatMessage.tool("call-1", "echoed"));

        List<ChatMessage> messages = store.load(id, 10);

        assertEquals(2, messages.size());
        assertEquals("demo_echo", messages.get(0).toolCalls().get(0).name());
        assertEquals("hello", messages.get(0).toolCalls().get(0).arguments().path("value").asString());
        assertEquals("call-1", messages.get(1).toolCallId());
        assertEquals("echoed", messages.get(1).content());
    }

    @Test
    void dropsIncompleteToolCallGroupsBeforeBuildingModelContext() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 20, 100);
        String id = context.open(null, "incomplete tool chain");
        ObjectMapper mapper = new ObjectMapper();
        context.append(id, ChatMessage.assistant(null, List.of(
                new ToolCall("call-1", "first", mapper.createObjectNode()),
                new ToolCall("call-2", "second", mapper.createObjectNode()))));
        context.append(id, ChatMessage.tool("call-1", "first result"));
        context.append(id, ChatMessage.user("continue"));

        ContextWindow window = context.window(id);

        assertEquals(List.of("continue"), window.messages().stream()
                .map(ChatMessage::content).toList());
        assertTrue(window.truncated());
    }

    @Test
    void contextWindowKeepsNewestMessagesWithinTokenBudget() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 10, 4);
        String id = context.open(null, "budget");
        context.append(id, ChatMessage.user("1234567890"));
        context.append(id, ChatMessage.assistant("old", List.of()));
        context.append(id, ChatMessage.user("new"));

        ContextWindow window = context.window(id);
        assertEquals(2, window.messages().size());
        assertEquals("old", window.messages().get(0).content());
        assertEquals("new", window.messages().get(1).content());
        assertTrue(window.truncated());
        assertTrue(window.estimatedTokens() <= 4);
    }

    @Test
    void modelContextWindowNarrowsGlobalBudget() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 10, 100);
        String id = context.open(null, "model budget");
        context.append(id, ChatMessage.user("1234567890"));
        context.append(id, ChatMessage.assistant("old", List.of()));
        context.append(id, ChatMessage.user("new"));

        ContextWindow window = context.window(id, 4);

        assertEquals(4, window.maxTokens());
        assertEquals(List.of("old", "new"), window.messages().stream().map(ChatMessage::content).toList());
    }

    @Test
    void summaryCoverageCountsAbsoluteMessagesNotTheTrimmedWindow() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 2, 10_000);
        String id = context.open(null, "absolute coverage");
        for (int index = 0; index < 10; index++) {
            context.append(id, ChatMessage.user("message-" + index));
        }
        store.saveSummary(id, new ConversationSummary("first seven messages summarized", 7));

        ContextWindow window = context.window(id);

        assertEquals(List.of("message-8", "message-9"),
                window.messages().stream().filter(message -> !message.role().name().equals("SYSTEM"))
                        .map(ChatMessage::content).toList());
    }

    @Test
    void compactsHistoryIntoAnIndependentRollingSummary() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 10, 200);
        String id = context.open(null, "summary");
        context.append(id, ChatMessage.user("The release is Friday."));
        context.append(id, ChatMessage.assistant("Remember the migration checklist.", List.of()));
        context.append(id, ChatMessage.user("The database backup is required. " + "x".repeat(1000)));
        StringBuilder prompt = new StringBuilder();
        ChatModel summarizer = (messages, tools) -> {
            prompt.append(messages.get(1).content());
            return new ModelResponse("Release Friday; database backup required.",
                    List.of(), "stop");
        };

        assertEquals(true, context.compact(id, summarizer, null, null));
        ConversationSummary summary = store.loadSummary(id);
        assertEquals(3, summary.coveredMessageCount());
        assertTrue(prompt.toString().contains("The release is Friday."));
        assertTrue(context.window(id).messages().stream()
                .anyMatch(message -> message.content().contains("Release Friday")));
        assertEquals(false, context.compact(id, summarizer, null, null));

        prompt.setLength(0);
        context.append(id, ChatMessage.user("Use the staging environment first."));
        assertEquals(true, context.compact(id, summarizer, null, null));
        assertEquals(4, store.loadSummary(id).coveredMessageCount());
        assertTrue(prompt.toString().contains("Messages 3 through"));
    }

    @Test
    void staleSummaryCannotOverwriteAnAlreadyAdvancedSummary() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "summary race");
        assertEquals(true, store.saveSummaryIfNewer(id, new ConversationSummary("new", 10)));
        assertEquals(false, store.saveSummaryIfNewer(id, new ConversationSummary("old", 4)));
        assertEquals("new", store.loadSummary(id).content());
        assertEquals(10, store.loadSummary(id).coveredMessageCount());
    }

    @Test
    void appendingWithTheSameEventIdDoesNotDuplicateTheMessage() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "idempotent");

        store.append(id, "message-event-1", ChatMessage.user("once"));
        store.append(id, "message-event-1", ChatMessage.user("once"));

        assertEquals(List.of("once"), store.replay(id).stream().map(ChatMessage::content).toList());
    }

    @Test
    void usesProviderTokenizerForContextBudget() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 10, 100);
        String id = context.open(null, "provider tokenizer");
        context.append(id, ChatMessage.user("one"));
        context.append(id, ChatMessage.user("two"));

        ModelTokenizer tokenizer = message -> 60;
        ContextWindow window = context.window(id, 100, tokenizer);

        assertEquals(1, window.messages().size());
        assertEquals("two", window.messages().get(0).content());
        assertTrue(window.truncated());
    }

    @Test
    void collectsDynamicContextByPriorityWithinItsOwnBudgetAndIsolatesFailures() {
        ContextManager context = new ContextManager(new InMemoryConversationStore(), 10, 20, 3);
        AtomicBoolean called = new AtomicBoolean();
        AutoCloseable registration = context.registerProvider(new ContextProvider() {
            @Override
            public String id() {
                return "fixture";
            }

            @Override
            public List<ContextFragment> provide(ContextRequest request) {
                called.set("find release notes".equals(request.query()));
                return List.of(new ContextFragment("high", "important", 10),
                        new ContextFragment("low", "later", 1));
            }
        });
        context.registerProvider(new ContextProvider() {
            @Override
            public String id() {
                return "broken";
            }

            @Override
            public List<ContextFragment> provide(ContextRequest request) {
                throw new IllegalStateException("fixture failure");
            }
        });

        ContextSnapshot snapshot = context.collect(
                new ContextRequest("conversation", "find release notes", "model", "agent", "execution"),
                message -> 2);

        assertTrue(called.get());
        assertEquals(List.of("high"), snapshot.fragments().stream().map(ContextFragment::title).toList());
        assertTrue(snapshot.truncated());
        assertEquals(List.of("broken: fixture failure"), snapshot.errors());
        assertTrue(snapshot.promptText().contains("important"));

        try {
            registration.close();
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
        assertEquals(List.of("broken"), context.providerIds());
    }

    @Test
    void forksReplaysAndSearchesAConversation() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 10);
        String source = context.open(null, "source");
        context.append(source, ChatMessage.user("The release is Friday."));
        context.append(source, ChatMessage.assistant("Prepare the migration checklist.", List.of()));

        assertEquals(2, context.replay(source).size());
        assertEquals(List.of("Prepare the migration checklist."),
                context.search(source, "migration", 20).stream().map(ConversationSearchResult::content).toList());

        String fork = context.fork(source, "release fork");
        assertEquals(List.of("The release is Friday.", "Prepare the migration checklist."),
                context.replay(fork).stream().map(ChatMessage::content).toList());
        assertEquals("release fork", context.conversations(20).stream()
                .filter(info -> info.id().equals(fork)).findFirst().orElseThrow().title());
        assertEquals(1, store.eventLog().read(fork).stream()
                .filter(event -> event.type().equals(io.github.git13166956007.aster.session.event.SessionEventTypes.CREATED))
                .count());
        assertEquals(1, store.eventLog().read(fork).stream()
                .filter(event -> event.type().equals(io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE))
                .count());
    }

    @Test
    void listsRenamesSearchesAcrossAndDeletesConversations() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager context = new ContextManager(store, 10);
        String first = context.open(null, "Release notes");
        context.append(first, ChatMessage.user("Prepare the migration checklist."));
        String second = context.open(null, "Design review");
        context.append(second, ChatMessage.user("Review the migration rollout."));

        assertEquals(2, context.conversations(20).size());
        assertEquals(2, context.searchAll("migration", 20).size());
        ConversationInfo renamed = context.rename(first, "Release planning");
        assertEquals("Release planning", renamed.title());
        assertTrue(context.delete(second));
        assertEquals(1, context.conversations(20).size());
        assertEquals(first, context.conversations(20).get(0).id());
    }

    @Test
    void derivesConversationMetadataFromSessionEvents() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "Initial title");
        store.append(id, ChatMessage.user("hello"));
        store.rename(id, "Renamed title");

        ConversationInfo info = store.list(10).get(0);
        assertEquals("Renamed title", info.title());
        assertEquals(1, info.messageCount());
        assertEquals(List.of("hello"), store.search("HELLO", 10).stream()
                .map(ConversationSearchResult::content).toList());
    }

    @Test
    void deletedSessionProjectionDoesNotFallBackToCachedMessages() throws Exception {
        InMemoryConversationStore store = new InMemoryConversationStore();
        String id = store.open(null, "Delete me");
        store.append(id, ChatMessage.user("must disappear"));
        store.delete(id);

        assertEquals(List.of(), store.load(id, 10));
        assertEquals(List.of(), store.search("must disappear", 10));
        assertEquals(1, store.eventLog().read(id).stream()
                .filter(event -> event.type().equals(io.github.git13166956007.aster.session.event.SessionEventTypes.DELETED))
                .count());
    }
}
