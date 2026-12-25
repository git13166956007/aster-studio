package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class WorkspaceToolProviderTest {
    @TempDir
    Path root;

    @Test
    void readsListsAndWritesOnlyInsideTheWorkspace() throws Exception {
        Files.createDirectories(root.resolve("docs"));
        boolean secureDirectories;
        try (var stream = Files.newDirectoryStream(root)) {
            secureDirectories = stream instanceof java.nio.file.SecureDirectoryStream<?> || MacSafeFileChannel.supported();
        }
        String prefix = secureDirectories ? "docs/" : "";
        Files.writeString(root.resolve(prefix + "readme.txt"), "hello");
        ToolRegistry registry = new ToolRegistry();
        new WorkspaceToolProvider(root, 1024, 1024, true, new ObjectMapper()).register(registry);

        assertTrue(registry.definitions().stream().anyMatch(tool -> tool.name().equals("workspace_read_file")));
        assertEquals("hello", registry.execute("workspace_read_file", new ObjectMapper().readTree(
                "{\"path\":\"" + prefix + "readme.txt\"}")));
        assertTrue(registry.execute("workspace_list_files", new ObjectMapper().readTree(
                "{\"path\":\"" + (secureDirectories ? "docs" : ".") + "\"}" )).contains("readme.txt"));
        assertThrows(ToolApprovalRequiredException.class, () -> registry.execute("workspace_write_file",
                new ObjectMapper().readTree("{\"path\":\"" + prefix + "out.txt\",\"content\":\"written\"}")));
        registry.executeApproved("workspace_write_file", new ObjectMapper().readTree(
                "{\"path\":\"" + prefix + "out.txt\",\"content\":\"written\"}"), null);
        assertEquals("written", Files.readString(root.resolve(prefix + "out.txt")));
        if (!secureDirectories && !MacSafeFileChannel.supported()) {
            assertThrows(IllegalStateException.class, () -> registry.execute("workspace_read_file",
                    new ObjectMapper().readTree("{\"path\":\"docs/readme.txt\"}")));
        }
    }

    @Test
    void rejectsTraversalSymlinksAndOversizedFiles() throws Exception {
        Files.writeString(root.resolve("large.txt"), "123456");
        ToolRegistry registry = new ToolRegistry();
        new WorkspaceToolProvider(root, 5, 5, true, new ObjectMapper()).register(registry);

        assertThrows(IllegalArgumentException.class, () -> registry.execute("workspace_read_file",
                new ObjectMapper().readTree("{\"path\":\"../outside.txt\"}")));
        assertThrows(IllegalArgumentException.class, () -> registry.execute("workspace_read_file",
                new ObjectMapper().readTree("{\"path\":\"large.txt\"}")));
        assertThrows(IllegalArgumentException.class, () -> registry.executeApproved("workspace_write_file",
                new ObjectMapper().readTree("{\"path\":\"../outside.txt\",\"content\":\"x\"}"), null));
    }

    @Test
    void doesNotExposeWriteToolWhenWritesAreDisabled() {
        ToolRegistry registry = new ToolRegistry();
        new WorkspaceToolProvider(root, 1024, 1024, false, new ObjectMapper()).register(registry);

        assertTrue(registry.definitions().stream().noneMatch(tool -> tool.name().equals("workspace_write_file")));
    }

    @Test
    void macNativeNestedAccessRejectsParentSymlinks(@TempDir Path outside) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(MacSafeFileChannel.supported());
        Files.createDirectory(root.resolve("nested"));
        Files.writeString(root.resolve("nested/read.txt"), "inside");
        Files.writeString(outside.resolve("secret.txt"), "outside");
        Files.createSymbolicLink(root.resolve("link"), outside);
        ToolRegistry registry = new ToolRegistry();
        ObjectMapper mapper = new ObjectMapper();
        new WorkspaceToolProvider(root, 1024, 1024, true, mapper).register(registry);
        assertEquals("inside", registry.execute("workspace_read_file", mapper.readTree("{\"path\":\"nested/read.txt\"}")));
        registry.executeApproved("workspace_write_file", mapper.readTree(
                "{\"path\":\"nested/out.txt\",\"content\":\"written\"}"), null);
        assertEquals("written", Files.readString(root.resolve("nested/out.txt")));
        assertThrows(IllegalArgumentException.class, () -> registry.execute("workspace_read_file",
                mapper.readTree("{\"path\":\"link/secret.txt\"}")));
        assertThrows(IllegalArgumentException.class, () -> registry.executeApproved("workspace_write_file",
                mapper.readTree("{\"path\":\"link/secret.txt\",\"content\":\"tamper\"}"), null));
        String listing = registry.execute("workspace_list_files", mapper.readTree("{\"path\":\".\",\"recursive\":true}"));
        assertTrue(listing.contains("nested/read.txt"));
        assertTrue(!listing.contains("link/secret.txt"));
        assertEquals("outside", Files.readString(outside.resolve("secret.txt")));
    }
}
