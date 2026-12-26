package io.github.git13166956007.aster.memory;

import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Progressive-read tools for the workspace's single MEMORY.md document. */
public final class WorkspaceMemoryToolProvider {
    private final WorkspaceMemoryDocument document;
    private final ObjectMapper objectMapper;
    private final MemoryManager memoryManager;

    public WorkspaceMemoryToolProvider(WorkspaceMemoryDocument document, ObjectMapper objectMapper) {
        this(document, objectMapper, null);
    }

    public WorkspaceMemoryToolProvider(WorkspaceMemoryDocument document, ObjectMapper objectMapper,
                                       MemoryManager memoryManager) {
        this.document = document;
        this.objectMapper = objectMapper;
        this.memoryManager = memoryManager;
    }

    public void register(ToolRegistry registry) {
        registry.register(new ToolDefinition("memory_outline",
                "List the Markdown headings in the active workspace MEMORY.md without returning the full body.",
                emptySchema()), this::outline);
        registry.register(new ToolDefinition("memory_read",
                "Read a character page of the active workspace MEMORY.md. Pass the version and continue at nextOffset.",
                schema(false)), this::read);
    }

    private String outline(JsonNode arguments) throws Exception {
        if (memoryManager != null) memoryManager.recoverWorkspace(null);
        var value = document.read(null, 0, 20_000);
        java.util.List<String> headings = new java.util.ArrayList<String>();
        int lineNumber = 0;
        for (String line : value.content().lines().toList()) {
            lineNumber++;
            if (line.startsWith("#") && line.matches("^#{1,6}\\s+.*")) {
                headings.add(lineNumber + ": " + line.substring(0, Math.min(200, line.length())));
                if (headings.size() >= 20) break;
            }
        }
        ObjectNode result = objectMapper.createObjectNode();
        result.put("path", value.path());
        result.put("version", value.version());
        result.put("totalLines", value.totalLines());
        result.put("truncated", value.hasMore() || headings.size() >= 20);
        result.set("headings", objectMapper.valueToTree(headings));
        return objectMapper.writeValueAsString(result);
    }

    private String read(JsonNode arguments) throws Exception {
        if (memoryManager != null) memoryManager.recoverWorkspace(null);
        int offset = arguments == null ? 0 : Math.max(0, arguments.path("offset").asInt(0));
        int limit = arguments == null ? 2000 : Math.max(1, Math.min(arguments.path("limit").asInt(2000), 4000));
        String version = arguments == null ? null : arguments.path("version").asText(null);
        return objectMapper.writeValueAsString(document.readCharacters(null, version, offset, limit));
    }

    private ObjectNode schema(boolean includeLimitOnly) {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        if (!includeLimitOnly) {
            properties.putObject("offset").put("type", "integer").put("minimum", 0);
            properties.putObject("version").put("type", "string");
        }
        properties.putObject("limit").put("type", "integer").put("minimum", 1).put("maximum", 4000);
        return schema;
    }

    private ObjectNode emptySchema() {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        schema.putObject("properties");
        return schema;
    }
}
