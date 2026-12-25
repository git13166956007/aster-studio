package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class ReadOnlyInspectionTest {
    @TempDir Path root;

    @Test
    void gitFileCannotBeInterpretedAsAnOptionAndInspectionRequiresReadOnlySandbox() throws Exception {
        var registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                10000, 10000, false, 10, 10000, Set.of());
        AtomicReference<List<String>> command = new AtomicReference<>();
        WorkspaceSandbox fake = new WorkspaceSandbox() {
            public String id() { return "test"; }
            public Process start(List<String> args, Path workspace, Path cwd, String network) {
                throw new AssertionError("inspection must not use writable start");
            }
            public Process startReadOnly(List<String> args, Path workspace, Path cwd, String network) throws IOException {
                command.set(List.copyOf(args));
                return new ProcessBuilder("true").start();
            }
        };
        var tools = new ToolRegistry();
        var mapper = new ObjectMapper();
        new GitToolProvider(registry, mapper, fake).register(tools);
        tools.execute("workspace_git_diff", mapper.createObjectNode().put("file", "--output=/workspace/MEMORY.md"));
        assertEquals(List.of("git", "diff", "--", "--output=/workspace/MEMORY.md"), command.get());

        var hostTools = new ToolRegistry();
        new GitToolProvider(registry, mapper, new HostWorkspaceSandbox()).register(hostTools);
        assertTrue(hostTools.execute("workspace_git_status", mapper.createObjectNode())
                .contains("cannot guarantee a read-only workspace"));
    }

    @Test
    void dockerInspectionIsActuallyReadOnlyEvenWhenWorkspaceIsWritable() throws Exception {
        Assumptions.assumeTrue(dockerAvailable(), "Docker daemon unavailable");
        Path special = Files.createDirectory(root.resolve("comma,quote\""));
        var sandbox = new DockerWorkspaceSandbox(
                "debian@sha256:09afc6087a444deec19abd798c3329eb75ced50e45e37455e4fe638ef4bc84db",
                "256m", 0.5, false);
        for (Path workspace : List.of(root, special)) {
            Files.writeString(workspace.resolve("MEMORY.md"), "original");
            Process process = sandbox.startReadOnly(List.of("sh", "-c",
                    "echo overwritten > /workspace/MEMORY.md; touch /workspace/new-file"), workspace, workspace, null);
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
            String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertNotEquals(0, process.exitValue(), output);
            assertTrue(output.contains("Read-only file system"), output);
            assertEquals("original", Files.readString(workspace.resolve("MEMORY.md")));
            assertFalse(Files.exists(workspace.resolve("new-file")));
        }
    }

    @Test
    void lspPassesFileAndTreatsFailuresAndGrepArgumentsCorrectly() throws Exception {
        var registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                10000, 10000, false, 10, 10000, Set.of());
        Files.writeString(root.resolve("check.sh"), "echo hello\n");
        AtomicReference<List<String>> command = new AtomicReference<>();
        WorkspaceSandbox fake = new WorkspaceSandbox() {
            public String id() { return "test"; }
            public Process start(List<String> args, Path workspace, Path cwd, String network) {
                throw new AssertionError("inspection must be read-only");
            }
            public Process startReadOnly(List<String> args, Path workspace, Path cwd, String network) throws IOException {
                command.set(List.copyOf(args));
                return new ProcessBuilder("sh", "-c", "exit 2").start();
            }
        };
        var tools = new ToolRegistry();
        var mapper = new ObjectMapper();
        new LspToolProvider(registry, mapper, fake).register(tools);
        assertTrue(tools.execute("lsp_diagnostics", mapper.createObjectNode().put("file", "check.sh"))
                .contains("exited with code 2"));
        assertEquals(List.of("shellcheck", "/workspace/check.sh"), command.get());
        assertTrue(tools.execute("lsp_references", mapper.createObjectNode().put("query", "--help"))
                .contains("reference search error"));
        assertEquals(List.of("grep", "-rn", "-I", "--include=*", "--", "--help", "."), command.get());
    }

    private static boolean dockerAvailable() {
        try {
            Process process = new ProcessBuilder("docker", "info").redirectErrorStream(true).start();
            return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception exception) { return false; }
    }
}
