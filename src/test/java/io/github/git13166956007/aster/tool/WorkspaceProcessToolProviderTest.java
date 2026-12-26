package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class WorkspaceProcessToolProviderTest {
    @TempDir
    Path root;

    @Test
    void runsOnlyAllowlistedCommandsAfterApproval() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ToolRegistry registry = new ToolRegistry();
        try (WorkspaceProcessToolProvider provider = new WorkspaceProcessToolProvider(root, Set.of("printf"), 10,
                1024, mapper, new HostWorkspaceSandbox())) {
            provider.register(registry);
            JsonNode arguments = mapper.readTree("{\"command\":\"printf\",\"arguments\":[\"hello\"]}");
            assertThrows(ToolApprovalRequiredException.class, () -> registry.execute("workspace_exec", arguments));
            JsonNode result = mapper.readTree(registry.executeApproved("workspace_exec", arguments, null));
            assertEquals(0, result.path("exitCode").asInt());
            assertEquals("host", result.path("sandbox").asText());
            assertEquals("hello", result.path("output").asText());
        }
    }

    @Test
    void rejectsCommandsOutsideTheAllowlist() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ToolRegistry registry = new ToolRegistry();
        try (WorkspaceProcessToolProvider provider = new WorkspaceProcessToolProvider(root, Set.of("printf"), 10,
                1024, mapper, new HostWorkspaceSandbox())) {
            provider.register(registry);
            assertThrows(IllegalArgumentException.class, () -> registry.executeApproved("workspace_exec",
                    mapper.readTree("{\"command\":\"sh\"}"), null));
            assertTrue(registry.list().stream().anyMatch(tool -> tool.name().equals("workspace_exec")));
        }
    }

    @Test
    void reportsTimeoutAndDoesNotLeaveTheProcessRunning() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ToolRegistry registry = new ToolRegistry();
        try (WorkspaceProcessToolProvider provider = new WorkspaceProcessToolProvider(root, Set.of("sleep"), 1,
                1024, mapper, new HostWorkspaceSandbox())) {
            provider.register(registry);
            JsonNode result = mapper.readTree(registry.executeApproved("workspace_exec",
                    mapper.readTree("{\"command\":\"sleep\",\"arguments\":[\"5\"]}"), null));
            assertEquals(true, result.path("timedOut").asBoolean());
            assertEquals(-1, result.path("exitCode").asInt());
        }
    }

    @Test
    void outputDirectorySymlinkCannotWriteOutsideTheWorkspace(@TempDir Path outside) throws Exception {
        java.nio.file.Files.createSymbolicLink(root.resolve(".aster"), outside);
        ObjectMapper mapper = new ObjectMapper();
        ToolRegistry registry = new ToolRegistry();
        try (WorkspaceProcessToolProvider provider = new WorkspaceProcessToolProvider(root, Set.of("printf"), 10,
                1024, mapper, new HostWorkspaceSandbox())) {
            provider.register(registry);
            try {
                var result = mapper.readTree(registry.executeApproved("workspace_exec",
                        mapper.readTree("{\"command\":\"printf\",\"arguments\":[\"hello\"]}"), null));
                assertTrue(result.path("outputArtifact").isMissingNode());
            } catch (java.io.IOException | IllegalArgumentException expected) {
                // Secure directory implementations reject the symlink outright.
            }
        }
        try (var entries = java.nio.file.Files.list(outside)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void dockerSandboxValidatesIsolationArgumentsWithoutUsingAShell() {
        DockerWorkspaceSandbox sandbox = new DockerWorkspaceSandbox("debian:stable-slim", "256m", 0.5, false);
        assertEquals("docker", sandbox.id());
        IllegalArgumentException invalidMemory = assertThrows(IllegalArgumentException.class,
                () -> new DockerWorkspaceSandbox("debian:stable-slim", "256", 0.5, false));
        assertTrue(invalidMemory.getMessage().contains("sandbox memory"));
        IllegalArgumentException invalidCpus = assertThrows(IllegalArgumentException.class,
                () -> new DockerWorkspaceSandbox("debian:stable-slim", "256m", 0, true));
        assertTrue(invalidCpus.getMessage().contains("sandbox cpus"));
    }

    @Test
    void dockerSandboxAddsReadOnlyMountOnlyWhenConfigured() {
        DockerWorkspaceSandbox readOnly = new DockerWorkspaceSandbox(
                "debian:stable-slim", "256m", 0.5, true);
        DockerWorkspaceSandbox writable = new DockerWorkspaceSandbox(
                "debian:stable-slim", "256m", 0.5, false);

        assertThat(readOnly.buildCommand(List.of("printf", "hello"), root)).contains(
                "--mount=type=bind,source=" + root.toAbsolutePath().normalize()
                        + ",target=/workspace,readonly,bind-recursive=disabled,bind-propagation=rprivate");
        assertThat(writable.buildCommand(List.of("printf", "hello"), root)).contains(
                "--mount=type=bind,source=" + root.toAbsolutePath().normalize()
                        + ",target=/workspace,bind-recursive=disabled,bind-propagation=rprivate");
        assertThat(writable.buildCommand(List.of("printf", "hello"), root)).doesNotContain(
                "--volume=" + root.toAbsolutePath().normalize() + ":/workspace:ro");
        assertThat(writable.buildCommand(List.of("printf", "hello"), root, root, null, null, true)).contains(
                "--mount=type=bind,source=" + root.toAbsolutePath().normalize()
                        + ",target=/workspace,readonly,bind-recursive=disabled,bind-propagation=rprivate");
    }

    @Test
    void dockerSandboxAppliesTheBaselineIsolationControls() {
        DockerWorkspaceSandbox sandbox = new DockerWorkspaceSandbox(
                "debian:stable-slim", "256m", 0.5, false);
        var command = sandbox.buildCommand(List.of("sh", "-c", "echo safe"), root);
        assertThat(command).contains("--network=none", "--cap-drop=ALL",
                "--pids-limit=128", "--read-only", "--security-opt=no-new-privileges");
        assertThat(String.join(" ", command)).contains("--tmpfs=/tmp:rw,noexec,nosuid,nodev,size=64m");
        assertThat(command).doesNotContain("--privileged");
    }

    @Test
    void dockerSandboxRejectsWorkingDirectoryOutsideTheWorkspaceRoot() {
        DockerWorkspaceSandbox sandbox = new DockerWorkspaceSandbox(
                "debian:stable-slim", "256m", 0.5, false);
        assertThrows(IllegalArgumentException.class,
                () -> sandbox.buildCommand(List.of("pwd"), root, root.getParent(), null));
    }
}
