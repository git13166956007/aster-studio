package io.github.git13166956007.aster.agent;

import io.github.git13166956007.aster.run.InMemoryRunStore;
import io.github.git13166956007.aster.run.RunManager;
import io.github.git13166956007.aster.test.AgentTestSupport;
import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParallelToolExecutionTest {

    @Test
    void delegatesMultipleSubAgentsInParallelInRunDetailed() throws Exception {
        RunManager runs = new RunManager(new InMemoryRunStore());
        SubAgentProfileRegistry profiles = new SubAgentProfileRegistry(new InMemorySubAgentProfileStore(), 8);
        SubAgentProfile workerA = profiles.create("Worker A", AgentMode.EXECUTION, null, "prompt A", 4,
                List.of(), List.of(), true, 16, 30, 4, 50, 1.0, 4, List.of());
        SubAgentProfile workerB = profiles.create("Worker B", AgentMode.EXECUTION, null, "prompt B", 4,
                List.of(), List.of(), true, 16, 30, 4, 50, 1.0, 4, List.of());

        CountDownLatch bothStarted = new CountDownLatch(2);
        List<List<ChatMessage>> parentMessagesSeen = new CopyOnWriteArrayList<>();
        AtomicInteger parentTurn = new AtomicInteger();

        ChatModel model = (messages, definitions) -> {
            String lastUser = messages.stream()
                    .filter(m -> m.role() == ChatMessage.Role.USER)
                    .reduce((first, second) -> second)
                    .map(ChatMessage::content)
                    .orElse("");
            if (lastUser.startsWith("TASK_A")) {
                bothStarted.countDown();
                try {
                    assertTrue(bothStarted.await(3, TimeUnit.SECONDS), "expected sub-agents to run in parallel");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                return new ModelResponse("RESULT_A", List.of(), "stop");
            }
            if (lastUser.startsWith("TASK_B")) {
                bothStarted.countDown();
                try {
                    assertTrue(bothStarted.await(3, TimeUnit.SECONDS), "expected sub-agents to run in parallel");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                return new ModelResponse("RESULT_B", List.of(), "stop");
            }

            int turn = parentTurn.getAndIncrement();
            parentMessagesSeen.add(List.copyOf(messages));
            if (turn == 0) {
                return new ModelResponse(null, List.of(
                        delegateCall("call-a", workerA.id(), "TASK_A"),
                        delegateCall("call-b", workerB.id(), "TASK_B")), "tool_calls");
            }
            return new ModelResponse("DONE", List.of(), "stop");
        };

        AgentLoop loop = AgentTestSupport.loop(model, new ToolRegistry(), null, null, null, runs, null, null, 4);
        loop.setSubAgentRunner(new SubAgentRunner(loop, profiles, runs));
        try {
            AgentRunResult result = loop.runDetailed("Run both", null, List.of(), null, null, AgentMode.EXECUTION);
            assertEquals("DONE", result.answer());
            assertEquals(2, result.trace().stream().filter(e -> "tool".equals(e.type())).count());
            List<ChatMessage> toolMessages = parentMessagesSeen.get(1).stream()
                    .filter(m -> m.role() == ChatMessage.Role.TOOL)
                    .toList();
            assertEquals(2, toolMessages.size());
            assertEquals("call-a", toolMessages.get(0).toolCallId());
            assertTrue(toolMessages.get(0).content().contains("RESULT_A"));
            assertEquals("call-b", toolMessages.get(1).toolCallId());
            assertTrue(toolMessages.get(1).content().contains("RESULT_B"));
        } finally {
            loop.close();
        }
    }

    @Test
    void delegatesMultipleSubAgentsInParallelInRunStreaming() throws Exception {
        RunManager runs = new RunManager(new InMemoryRunStore());
        SubAgentProfileRegistry profiles = new SubAgentProfileRegistry(new InMemorySubAgentProfileStore(), 8);
        SubAgentProfile workerA = profiles.create("Worker A", AgentMode.EXECUTION, null, "prompt A", 4,
                List.of(), List.of(), true, 16, 30, 4, 50, 1.0, 4, List.of());
        SubAgentProfile workerB = profiles.create("Worker B", AgentMode.EXECUTION, null, "prompt B", 4,
                List.of(), List.of(), true, 16, 30, 4, 50, 1.0, 4, List.of());

        CountDownLatch bothStarted = new CountDownLatch(2);
        AtomicInteger parentTurn = new AtomicInteger();

        ChatModel model = new ChatModel() {
            @Override
            public ModelResponse complete(List<ChatMessage> messages, List<ToolDefinition> definitions) {
                return handle(messages);
            }

            @Override
            public ModelResponse stream(List<ChatMessage> messages, List<ToolDefinition> definitions,
                                        String apiKey, ModelStreamListener listener) {
                ModelResponse response = handle(messages);
                if (response.content() != null) listener.onText(response.content());
                return response;
            }

            private ModelResponse handle(List<ChatMessage> messages) {
                String lastUser = messages.stream()
                        .filter(m -> m.role() == ChatMessage.Role.USER)
                        .reduce((first, second) -> second)
                        .map(ChatMessage::content)
                        .orElse("");
                if (lastUser.startsWith("STREAM_A") || lastUser.startsWith("STREAM_B")) {
                    bothStarted.countDown();
                    try {
                        assertTrue(bothStarted.await(3, TimeUnit.SECONDS), "expected streaming sub-agents to overlap");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    return new ModelResponse(lastUser.startsWith("STREAM_A") ? "OUT_A" : "OUT_B", List.of(), "stop");
                }
                if (parentTurn.getAndIncrement() == 0) {
                    return new ModelResponse(null, List.of(
                            delegateCall("sc-a", workerA.id(), "STREAM_A"),
                            delegateCall("sc-b", workerB.id(), "STREAM_B")), "tool_calls");
                }
                return new ModelResponse("STREAM_DONE", List.of(), "stop");
            }
        };

        List<String> toolResultsInOrder = new ArrayList<>();
        AgentLoop loop = AgentTestSupport.loop(model, new ToolRegistry(), null, null, null, runs, null, null, 4);
        loop.setSubAgentRunner(new SubAgentRunner(loop, profiles, runs));
        try {
            AgentRunResult result = loop.runStreaming("Run both", null, List.of(), null, null, AgentMode.EXECUTION,
                    new AgentStreamListener() {
                        @Override public void onText(String delta) { }
                        @Override public void onToolCall(ToolCall call) { }
                        @Override public void onToolResult(AgentTraceEvent event) {
                            toolResultsInOrder.add(event.result());
                        }
                    });
            assertEquals("STREAM_DONE", result.answer());
            assertEquals(2, toolResultsInOrder.size());
            assertTrue(toolResultsInOrder.get(0).contains("OUT_A"));
            assertTrue(toolResultsInOrder.get(1).contains("OUT_B"));
        } finally {
            loop.close();
        }
    }

    @Test
    void executesReadOnlyToolsInParallelAndPreservesOrder() throws Exception {
        ToolRegistry tools = new ToolRegistry();
        CountDownLatch bothStarted = new CountDownLatch(2);
        tools.register(new ToolDefinition("workspace_read_file", "read", emptyObjectSchema()), arguments -> {
            bothStarted.countDown();
            if (!bothStarted.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("read did not run in parallel");
            return "READ_OK";
        });
        tools.setApprovalRequired("workspace_read_file", false);
        tools.register(new ToolDefinition("workspace_list_files", "list", emptyObjectSchema()), arguments -> {
            bothStarted.countDown();
            if (!bothStarted.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("list did not run in parallel");
            return "LIST_OK";
        });
        tools.setApprovalRequired("workspace_list_files", false);

        AtomicInteger turn = new AtomicInteger();
        ChatModel model = (messages, definitions) -> {
            if (turn.getAndIncrement() == 0) {
                return new ModelResponse(null, List.of(
                        new ToolCall("r-1", "workspace_read_file", JsonNodeFactory.instance.objectNode()),
                        new ToolCall("l-2", "workspace_list_files", JsonNodeFactory.instance.objectNode())), "tool_calls");
            }
            return new ModelResponse("READ_AND_LIST_DONE", List.of(), "stop");
        };

        AgentLoop loop = AgentTestSupport.loop(model, tools, 4);
        try {
            AgentRunResult result = loop.runDetailed("Inspect", null, List.of(), null, null, AgentMode.PLANNING);
            assertEquals("READ_AND_LIST_DONE", result.answer());
            List<AgentTraceEvent> toolEvents = result.trace().stream().filter(e -> "tool".equals(e.type())).toList();
            assertEquals(2, toolEvents.size());
            assertEquals("READ_OK", toolEvents.get(0).result());
            assertEquals("LIST_OK", toolEvents.get(1).result());
        } finally {
            loop.close();
        }
    }

    @Test
    void fallsBackToSerialForWriteToolsAndAskUser() throws Exception {
        ToolRegistry tools = new ToolRegistry();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        tools.register(new ToolDefinition("custom_write_tool", "write", emptyObjectSchema()), arguments -> {
            int now = active.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(60);
            } finally {
                active.decrementAndGet();
            }
            return "WRITE_OK";
        });
        tools.setApprovalRequired("custom_write_tool", false);
        tools.register(new ToolDefinition("ask_user", "ask", emptyObjectSchema()), arguments -> {
            int now = active.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(60);
            } finally {
                active.decrementAndGet();
            }
            return "ASK_OK";
        });
        tools.setApprovalRequired("ask_user", false);
        tools.register(new ToolDefinition("workspace_read_file", "read", emptyObjectSchema()), arguments -> {
            int now = active.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(60);
            } finally {
                active.decrementAndGet();
            }
            return "READ_OK";
        });
        tools.setApprovalRequired("workspace_read_file", false);

        AtomicInteger turn = new AtomicInteger();
        ChatModel model = (messages, definitions) -> {
            int current = turn.getAndIncrement();
            if (current == 0) {
                return new ModelResponse(null, List.of(
                        new ToolCall("w-1", "custom_write_tool", JsonNodeFactory.instance.objectNode().put("i", 1)),
                        new ToolCall("w-2", "custom_write_tool", JsonNodeFactory.instance.objectNode().put("i", 2))),
                        "tool_calls");
            }
            if (current == 1) {
                return new ModelResponse(null, List.of(
                        new ToolCall("a-1", "ask_user", JsonNodeFactory.instance.objectNode()),
                        new ToolCall("r-1", "workspace_read_file", JsonNodeFactory.instance.objectNode())),
                        "tool_calls");
            }
            return new ModelResponse("SERIAL_DONE", List.of(), "stop");
        };

        AgentLoop loop = AgentTestSupport.loop(model, tools, 4);
        try {
            AgentRunResult result = loop.runDetailed("Run serially", null, List.of(), null, null,
                    AgentMode.EXECUTION, null, null, AgentRunContext.standalone(),
                    io.github.git13166956007.aster.security.ApprovalMode.FULL_ACCESS);
            assertEquals("SERIAL_DONE", result.answer());
            assertEquals(1, maxConcurrent.get());
        } finally {
            loop.close();
        }
    }

    @Test
    void executesDependentSubAgentsSeriallyAcrossTurns() throws Exception {
        RunManager runs = new RunManager(new InMemoryRunStore());
        SubAgentProfileRegistry profiles = new SubAgentProfileRegistry(new InMemorySubAgentProfileStore(), 8);
        SubAgentProfile workerA = profiles.create("Worker A", AgentMode.EXECUTION, null, "prompt A", 4,
                List.of(), List.of(), true, 16, 30, 4, 50, 1.0, 4, List.of());
        SubAgentProfile workerB = profiles.create("Worker B", AgentMode.EXECUTION, null, "prompt B", 4,
                List.of(), List.of(), true, 16, 30, 4, 50, 1.0, 4, List.of());

        AtomicLong aFinishedAt = new AtomicLong();
        AtomicLong bStartedAt = new AtomicLong();
        AtomicInteger parentTurn = new AtomicInteger();

        ChatModel model = (messages, definitions) -> {
            String lastUser = messages.stream()
                    .filter(m -> m.role() == ChatMessage.Role.USER)
                    .reduce((first, second) -> second)
                    .map(ChatMessage::content)
                    .orElse("");
            if (lastUser.startsWith("STEP_1")) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                aFinishedAt.set(System.nanoTime());
                return new ModelResponse("OUTPUT_1", List.of(), "stop");
            }
            if (lastUser.startsWith("STEP_2")) {
                bStartedAt.set(System.nanoTime());
                assertTrue(lastUser.contains("OUTPUT_1"));
                return new ModelResponse("OUTPUT_2", List.of(), "stop");
            }

            int turn = parentTurn.getAndIncrement();
            if (turn == 0) {
                return new ModelResponse(null, List.of(delegateCall("s-1", workerA.id(), "STEP_1")), "tool_calls");
            }
            if (turn == 1) {
                return new ModelResponse(null, List.of(delegateCall("s-2", workerB.id(), "STEP_2 using OUTPUT_1")),
                        "tool_calls");
            }
            return new ModelResponse("CHAIN_DONE", List.of(), "stop");
        };

        AgentLoop loop = AgentTestSupport.loop(model, new ToolRegistry(), null, null, null, runs, null, null, 4);
        loop.setSubAgentRunner(new SubAgentRunner(loop, profiles, runs));
        try {
            AgentRunResult result = loop.runDetailed("Run chain", null, List.of(), null, null, AgentMode.EXECUTION);
            assertEquals("CHAIN_DONE", result.answer());
            assertTrue(bStartedAt.get() >= aFinishedAt.get(), "step 2 must start after step 1 completes");
        } finally {
            loop.close();
        }
    }

    private static ToolCall delegateCall(String callId, String profileId, String task) {
        ObjectNode args = JsonNodeFactory.instance.objectNode();
        args.put("profileId", profileId);
        args.put("task", task);
        return new ToolCall(callId, "delegate_to_subagent", args);
    }

    private static ObjectNode emptyObjectSchema() {
        return JsonNodeFactory.instance.objectNode().put("type", "object");
    }
}
