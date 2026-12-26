package io.github.git13166956007.aster.memory;

import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Searches MEMORY.md without loading the complete file into the model context. */
public final class WorkspaceMemorySearchTool {
    private final WorkspaceMemoryDocument document;
    private final ObjectMapper mapper;
    private final MemoryManager memoryManager;

    public WorkspaceMemorySearchTool(WorkspaceMemoryDocument document, ObjectMapper mapper) {
        this(document, mapper, null);
    }

    public WorkspaceMemorySearchTool(WorkspaceMemoryDocument document, ObjectMapper mapper,
                                     MemoryManager memoryManager) {
        this.document = document;
        this.mapper = mapper;
        this.memoryManager = memoryManager;
    }

    public void register(ToolRegistry registry) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        schema.putObject("properties").putObject("query").put("type", "string");
        schema.putArray("required").add("query");
        registry.register(new ToolDefinition("memory_search",
                "Search the active workspace MEMORY.md and return only matching lines with line numbers.",
                schema), this::search);
    }

    private String search(JsonNode arguments) throws Exception {
        if (memoryManager != null) memoryManager.recoverWorkspace(null);
        String query = arguments == null ? "" : arguments.path("query").asText("");
        if (query.isBlank()) throw new IllegalArgumentException("query must not be blank");
        var documentValue = document.read(null, 0, 20_000);
        String normalized = query.toLowerCase(java.util.Locale.ROOT);
        List<String> matches = new ArrayList<String>();
        int lineNumber = 0;
        for (String line : documentValue.content().lines().toList()) {
            lineNumber++;
            int match = line.toLowerCase(java.util.Locale.ROOT).indexOf(normalized);
            if (match >= 0) {
                int start = Math.max(0, match - 120);
                int end = Math.min(line.length(), start + 400);
                matches.add(lineNumber + ": " + (start > 0 ? "…" : "") + line.substring(start, end)
                        + (end < line.length() ? "…" : ""));
                if (matches.size() >= 10) break;
            }
        }
        ObjectNode result = mapper.createObjectNode();
        result.put("path", documentValue.path());
        result.put("version", documentValue.version());
        result.put("truncated", documentValue.hasMore() || matches.size() >= 10);
        result.set("matches", mapper.valueToTree(matches));
        return mapper.writeValueAsString(result);
    }
}
