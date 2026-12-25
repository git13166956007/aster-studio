package io.github.git13166956007.aster.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AsterClientTest {
    @Test
    void parsesSseEventsAndDispatchesCallbacks() throws Exception {
        String sseBody = ""
                + "event: ready\n"
                + "data: {\"status\":\"connected\",\"conversationId\":\"c1\"}\n\n"
                + "event: reasoning_delta\n"
                + "data: \"thinking...\"\n\n"
                + "event: delta\n"
                + "data: \"Hello\"\n\n"
                + "event: tool_call\n"
                + "data: {\"id\":\"tc1\",\"name\":\"time_now\",\"arguments\":{}}\n\n"
                + "event: delta\n"
                + "data: \" world\"\n\n"
                + "event: done\n"
                + "data: {\"conversationId\":\"c1\",\"answer\":\"Hello world\"}\n\n";

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/chat/stream", exchange -> {
            byte[] bytes = sseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        try (AsterClient client = AsterClient.create("http://127.0.0.1:" + server.getAddress().getPort())) {
            List<String> deltas = new ArrayList<>();
            List<Map<String, Object>> toolCalls = new ArrayList<>();
            AtomicReference<Map<String, Object>> doneRef = new AtomicReference<>();

            client.chatStream(ChatRequest.of("hi"), deltas::add, toolCalls::add, doneRef::set);

            assertThat(deltas).containsExactly("Hello", " world");
            assertThat(toolCalls).hasSize(1);
            assertThat(toolCalls.get(0)).containsEntry("id", "tc1").containsEntry("name", "time_now");
            assertThat(doneRef.get()).containsEntry("conversationId", "c1").containsEntry("answer", "Hello world");
        } finally {
            server.stop(0);
        }
    }
}
