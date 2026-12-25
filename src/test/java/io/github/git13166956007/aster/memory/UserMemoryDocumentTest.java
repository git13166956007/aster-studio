package io.github.git13166956007.aster.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class UserMemoryDocumentTest {
    @TempDir
    Path root;

    @AfterEach
    void clear() {
        SecurityContext.clear();
    }

    @Test
    void preferencesAreSeparatedByTenantAndUserAcrossWorkspaces() throws Exception {
        UserMemoryDocument document = new UserMemoryDocument(root, new ObjectMapper());
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        var saved = document.write(null, "- Prefer concise evidence-backed answers\n");
        assertTrue(document.context("answers").contains("evidence-backed"));

        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        assertEquals("", document.read(0, 100).content());
        assertThrows(IllegalArgumentException.class,
                () -> document.write(saved.version(), "- not bob's version"));

        SecurityContext.set(new Principal("alice", "other", Set.of()));
        assertEquals("", document.read(0, 100).content());
    }

    @Test
    void characterRangeEditPreservesUntouchedText() throws Exception {
        var document = new UserMemoryDocument(root, new ObjectMapper());
        document.write(null, "A".repeat(5000) + "😀tail");
        var page = document.readCharacters(null, 4000, 2000);
        document.replaceCharacters(page.version(), page.offset(), page.nextOffset(), "updated");
        assertEquals("A".repeat(4000) + "updated", document.readCharacters(null, 0, 4000).content() +
                document.readCharacters(null, 4000, 4000).content());
        assertThrows(IllegalArgumentException.class,
                () -> document.replaceCharacters(page.version(), 0, 1, "old"));
    }

    @Test
    void automaticAppendEnforcesTheSameSizeLimitAsManualWrites() throws Exception {
        UserMemoryDocument document = new UserMemoryDocument(root, new ObjectMapper());
        document.write(null, "x".repeat(1_999_990));
        assertThrows(IllegalArgumentException.class, () -> document.append("exceeds the limit"));
        assertEquals(1_999_990, document.read(0, 1).content().length());
    }

    @Test
    void automaticExtractionCountsUserMemoriesTowardTheSharedLimit() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        UserMemoryDocument document = new UserMemoryDocument(root, new ObjectMapper());
        MemoryManager manager = new MemoryManager(new InMemoryMemoryStore(), new ObjectMapper(),
                null, null, null, null, document);
        io.github.git13166956007.aster.agent.ChatModel extractor = (messages, tools) ->
                new io.github.git13166956007.aster.agent.ModelResponse(
                        "{\"memories\":[{\"scope\":\"user\",\"content\":\"First preference\"},"
                                + "{\"scope\":\"user\",\"content\":\"Second preference\"}]}",
                        java.util.List.of(), "stop");
        manager.extractAndSave(extractor, null, null, "conversation", "c-1", "hello", "hi", 1);
        String content = document.read(0, 20).content();
        assertTrue(content.contains("First preference"));
        assertTrue(!content.contains("Second preference"));
    }
}
