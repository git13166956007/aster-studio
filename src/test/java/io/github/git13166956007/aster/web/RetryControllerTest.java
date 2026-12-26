package io.github.git13166956007.aster.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.github.git13166956007.aster.agent.AgentLoop;
import io.github.git13166956007.aster.agent.AgentRunResult;
import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.attachment.AttachmentService;
import io.github.git13166956007.aster.attachment.ChatAttachment;
import io.github.git13166956007.aster.context.ContextManager;
import io.github.git13166956007.aster.context.InMemoryConversationStore;
import io.github.git13166956007.aster.model.ModelRegistry;
import io.github.git13166956007.aster.run.ChatTurnManager;
import io.github.git13166956007.aster.run.InMemoryChatTurnStore;
import io.github.git13166956007.aster.run.RunManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class RetryControllerTest {
    @Test
    void retryExecutesOnceWithOnlyEarlierHistoryAndKeepsOriginal() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String source = context.open(null, "source");
        store.append(source, "earlier-user", ChatMessage.user("earlier question"));
        store.append(source, "earlier-answer", ChatMessage.assistant("earlier answer", List.of()));
        store.append(source, "question", ChatMessage.user("retry question"));
        store.append(source, "old-answer", ChatMessage.assistant("old answer", List.of()));
        store.append(source, "later-user", ChatMessage.user("later question"));
        String requestId = UUID.randomUUID().toString();
        var agent = mock(AgentLoop.class);
        var seen = new AtomicReference<List<ChatMessage>>();
        var finished = new CountDownLatch(1);
        when(agent.runStreaming(anyString(), any(), anyList(), any(), any(), any(), anyString(), anyString(),
                any(), any(), any(), any())).thenAnswer(invocation -> {
            seen.set(List.copyOf(invocation.getArgument(2)));
            finished.countDown();
            return new AgentRunResult("new answer", List.of(), 1, requestId, null,
                    List.of(ChatMessage.assistant("new answer", List.of())));
        });
        var runs = mock(RunManager.class);
        when(runs.list()).thenReturn(List.of());
        var models = mock(ModelRegistry.class, RETURNS_DEEP_STUBS);
        when(models.resolve(any()).contextWindow()).thenReturn(1000);
        var turns = new ChatTurnManager(new InMemoryChatTurnStore());
        var controller = controller(context, agent, runs, models, turns);
        var request = new AsterController.RetryChatRequest(null, null, null, null, requestId, null, null);
        controller.retryMessage(source, "question", request);
        assertTrue(finished.await(5, TimeUnit.SECONDS));
        controller.retryMessage(source, "question", request);
        verify(agent, timeout(2000).times(1)).runStreaming(anyString(), any(), anyList(), any(), any(), any(),
                anyString(), anyString(), any(), any(), any(), any());
        var conflicting = new AsterController.RetryChatRequest(null, "other-model", null, null, requestId, null, null);
        assertEquals(409, assertThrows(ResponseStatusException.class,
                () -> controller.retryMessage(source, "question", conflicting)).getStatusCode().value());
        assertEquals(List.of("earlier question", "earlier answer"), seen.get().stream().map(ChatMessage::content).toList());
        assertEquals(5, context.replay(source).size());
        var versions = context.retryVersions(source, "question");
        assertEquals(2, versions.size());
        assertEquals("question", controller.replayConversation(source).get(2).eventId());
    }

    @Test
    void retryRejectsAnyEarlierAttachmentBeforeCreatingBranch() throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String source = context.open(null, "source");
        store.append(source, ChatMessage.user("attachment", List.of(new ChatAttachment(UUID.randomUUID().toString(), "a.txt", "text/plain", 1))));
        store.append(source, "question", ChatMessage.user("retry question"));
        var runs = mock(RunManager.class);
        when(runs.list()).thenReturn(List.of());
        var models = mock(ModelRegistry.class, RETURNS_DEEP_STUBS);
        when(models.resolve(any()).contextWindow()).thenReturn(1000);
        var controller = controller(context, mock(AgentLoop.class), runs, models, new ChatTurnManager(new InMemoryChatTurnStore()));
        var request = new AsterController.RetryChatRequest(null, null, null, null, UUID.randomUUID().toString(), null, null);
        var error = assertThrows(ContextManager.UnsupportedRetryAttachmentException.class,
                () -> controller.retryMessage(source, "question", request));
        assertTrue(controller.retryAttachmentUnsupported(error).getBody().error().contains("附件"));
        assertEquals(1, context.retryVersions(source, "question").size());
    }

    @Test
    void retryCopiesTargetMessageAttachmentsAndUsesSelectedModel(@TempDir Path tempDir) throws Exception {
        var store = new InMemoryConversationStore();
        var context = new ContextManager(store, 20, 1000);
        String source = context.open(null, "source");
        var attachments = new AttachmentService(tempDir, new ObjectMapper());
        ChatAttachment original = attachments.save(source, "SKILL.md", "text/markdown",
                "# Skill doc".getBytes(StandardCharsets.UTF_8));
        store.append(source, "question", ChatMessage.user("read this", List.of(original)));
        store.append(source, "failed-answer", ChatMessage.assistant("old failure", List.of()));

        String requestId = UUID.randomUUID().toString();
        var agent = mock(AgentLoop.class);
        var seenModel = new AtomicReference<String>();
        var seenAttachments = new AtomicReference<List<ChatAttachment>>();
        var finished = new CountDownLatch(1);
        when(agent.runStreaming(anyString(), any(), anyList(), any(), any(), any(), anyString(), anyString(),
                any(), any(), any(), any())).thenAnswer(invocation -> {
            seenModel.set(invocation.getArgument(3));
            io.github.git13166956007.aster.agent.AgentRunContext ctx = invocation.getArgument(8);
            seenAttachments.set(ctx.attachments());
            finished.countDown();
            return new AgentRunResult("ok", List.of(), 1, requestId, null,
                    List.of(ChatMessage.assistant("ok", List.of())));
        });
        var runs = mock(RunManager.class);
        when(runs.list()).thenReturn(List.of());
        var models = mock(ModelRegistry.class, RETURNS_DEEP_STUBS);
        when(models.resolve(any()).contextWindow()).thenReturn(1000);
        var controller = new AsterController(null, agent, context, null, null, null, null, models, null, null,
                null, null, null, null, null, null, null, null, null, null, null, runs, null,
                null, new ChatTurnManager(new InMemoryChatTurnStore()), null, null, new ObjectMapper(), null,
                attachments, new MockEnvironment());

        var request = new AsterController.RetryChatRequest(null, "new-model-id", null, null, requestId, null, null);
        controller.retryMessage(source, "question", request);
        assertTrue(finished.await(5, TimeUnit.SECONDS));
        assertEquals("new-model-id", seenModel.get());
        assertEquals(1, seenAttachments.get().size());
        assertEquals("SKILL.md", seenAttachments.get().get(0).name());
        assertNotEquals(original.fileId(), seenAttachments.get().get(0).fileId());
        assertEquals("# Skill doc", attachments.text(seenAttachments.get().get(0)));
    }

    private static AsterController controller(ContextManager context, AgentLoop agent, RunManager runs,
                                              ModelRegistry models, ChatTurnManager turns) {
        return new AsterController(null, agent, context, null, null, null, null, models, null, null,
                null, null, null, null, null, null, null, null, null, null, null, runs, null,
                null, turns, null, null, new ObjectMapper(), null, null, new MockEnvironment());
    }
}
