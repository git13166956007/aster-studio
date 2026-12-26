package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.context.ContextManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Bounded source lookup for compressed conversations. */
public final class ContextSourceToolProvider {
    private final ContextManager contexts;
    private final ObjectMapper mapper;

    public ContextSourceToolProvider(ContextManager contexts, ObjectMapper mapper) {
        this.contexts = contexts;
        this.mapper = mapper;
    }

    public void register(ToolRegistry registry) {
        ObjectNode search = mapper.createObjectNode();
        search.put("type", "object");
        ObjectNode searchProperties = search.putObject("properties");
        searchProperties.putObject("conversationId").put("type", "string");
        searchProperties.putObject("query").put("type", "string");
        searchProperties.putObject("limit").put("type", "integer");
        search.putArray("required").add("conversationId").add("query");
        registry.register(new ToolDefinition("context_search",
                "Search the original session source, not the summary. Returns event IDs, message indexes and bounded snippets.",
                search), this::search);

        ObjectNode read = mapper.createObjectNode();
        read.put("type", "object");
        ObjectNode properties = read.putObject("properties");
        properties.putObject("conversationId").put("type", "string");
        properties.putObject("messageIndex").put("type", "integer").put("minimum", 0);
        properties.putObject("field").put("type", "string").put("description", "content or toolArguments");
        properties.putObject("callIndex").put("type", "integer").put("minimum", 0);
        properties.putObject("offset").put("type", "integer").put("minimum", 0);
        properties.putObject("expectedEventId").put("type", "string")
                .put("description", "Pass the eventId from the first page to detect source changes.");
        properties.putObject("limit").put("type", "integer").put("minimum", 1).put("maximum", 4000);
        read.putArray("required").add("conversationId").add("messageIndex");
        registry.register(new ToolDefinition("context_read",
                "Read a bounded character page from one original message or tool-call argument. Continue with nextOffset and expectedEventId; relatedMessageIndexes link calls to results.",
                read), this::read);
    }

    private String search(JsonNode arguments) throws Exception {
        String id = arguments.path("conversationId").asText("");
        String query = arguments.path("query").asText("");
        int limit = Math.max(1, Math.min(arguments.path("limit").asInt(20), 50));
        return mapper.writeValueAsString(contexts.searchSource(id, query, limit));
    }

    private String read(JsonNode arguments) throws Exception {
        String id = arguments.path("conversationId").asText("");
        int index = arguments.path("messageIndex").asInt(-1);
        return mapper.writeValueAsString(contexts.readSourcePage(id, index,
                arguments.path("field").asText("content"), arguments.path("callIndex").asInt(0),
                arguments.path("offset").asInt(0), arguments.path("limit").asInt(2000),
                arguments.path("expectedEventId").asText(null)));
    }
}
