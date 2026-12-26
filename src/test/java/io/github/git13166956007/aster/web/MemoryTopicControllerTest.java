package io.github.git13166956007.aster.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class MemoryTopicControllerTest {

    @TempDir
    Path tempDir;

    private WorkspaceRegistry registry() {
        return new WorkspaceRegistry(
                new InMemoryWorkspaceStore(),
                tempDir.toString(),
                100_000,
                100_000,
                true,
                30,
                100_000,
                Set.of());
    }

    @Test
    void savesReadsListsAndSearchesTopics() throws Exception {
        WorkspaceRegistry registry = registry();
        String wsId = registry.list().get(0).id();
        Files.writeString(tempDir.resolve("MEMORY.md"), "Global Aster Studio convention");

        MemoryTopicController controller = new MemoryTopicController(registry);
        assertEquals(0, controller.listTopics(wsId).size());

        controller.putTopic(wsId, "architecture", Map.of("content", "Use MariaDB for persistence.\nToken quota guard enabled."));
        assertEquals(1, controller.listTopics(wsId).size());
        assertEquals("architecture", controller.listTopics(wsId).get(0).topic());

        var doc = controller.getTopic(wsId, "architecture");
        assertEquals("Use MariaDB for persistence.\nToken quota guard enabled.", doc.content());

        List<MemoryTopicController.SearchMatch> hits = controller.search(wsId, "quota");
        assertEquals(1, hits.size());
        assertEquals("architecture", hits.get(0).topic());
        assertEquals(2, hits.get(0).line());

        List<MemoryTopicController.SearchMatch> rootHits = controller.search(wsId, "aster studio");
        assertEquals(1, rootHits.size());
        assertEquals("MEMORY", rootHits.get(0).topic());
    }

    @Test
    void rejectsTraversalAndInvalidTopicNames() {
        WorkspaceRegistry registry = registry();
        String wsId = registry.list().get(0).id();
        MemoryTopicController controller = new MemoryTopicController(registry);

        for (String bad : List.of("../evil", "a/b", "bad..name", "space name")) {
            ResponseStatusException ex = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.putTopic(wsId, bad, Map.of("content", "x")));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }
    }
}
