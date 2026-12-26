package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceToolSchemasTest {
    private static final Set<String> ALLOWED_ROOT_KEYS = Set.of(
            "type", "properties", "required", "additionalProperties", "description");

    @Test
    void searchGitAndPatchToolSchemasFollowOpenAiFunctionSchema(@TempDir Path dir) {
        ObjectMapper mapper = new ObjectMapper();
        WorkspaceRegistry workspaces = new WorkspaceRegistry(
                new InMemoryWorkspaceStore(), dir.toString(), 100_000, 100_000, false, 30, 100_000, Set.of());
        ToolRegistry registry = new ToolRegistry();
        new SearchToolProvider(workspaces, mapper).register(registry);
        new GitToolProvider(workspaces, mapper, new HostWorkspaceSandbox()).register(registry);
        new PatchToolProvider(workspaces, mapper).register(registry);

        List<ToolDefinition> definitions = registry.definitions();
        assertEquals(6, definitions.size());
        for (ToolDefinition def : definitions) {
            JsonNode schema = def.parameters();
            assertEquals("object", schema.path("type").asText(), def.name() + " root type");
            assertTrue(schema.has("properties") && schema.get("properties").isObject(),
                    def.name() + " must define properties object");
            schema.propertyNames().forEach(key ->
                    assertTrue(ALLOWED_ROOT_KEYS.contains(key),
                            def.name() + " has invalid root schema key: " + key));
        }

        JsonNode patchHunkItem = definitions.stream()
                .filter(d -> "workspace_patch".equals(d.name()))
                .findFirst().orElseThrow()
                .parameters().path("properties").path("hunks").path("items");
        assertEquals("object", patchHunkItem.path("type").asText());
        assertEquals("string", patchHunkItem.path("properties").path("type").path("type").asText());
        assertEquals("string", patchHunkItem.path("properties").path("context").path("items").path("type").asText());
        assertEquals("string", patchHunkItem.path("properties").path("content").path("items").path("type").asText());
    }
}
