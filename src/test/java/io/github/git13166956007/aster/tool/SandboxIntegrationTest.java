package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class SandboxIntegrationTest {
    @TempDir
    Path root;

    @Test
    void dockerShellExecutionCannotAccessHostEnvironmentOrNetworkAndCanWriteOnlyWorkspace() throws Exception {
        Assumptions.assumeTrue(dockerAvailable(), "Docker daemon is not available");
        Files.writeString(root.resolve("input.txt"), "hello");
        Path outside = Files.createTempFile(root.getParent(), "aster-outside-sandbox-", ".txt");
        String quotedOutside = "'" + outside.toString().replace("'", "'\"'\"'") + "'";
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 10, 100_000, Set.of());
        ToolRegistry tools = new ToolRegistry();
        var sandbox = new DockerWorkspaceSandbox(
                "debian@sha256:09afc6087a444deec19abd798c3329eb75ced50e45e37455e4fe638ef4bc84db",
                "256m", 0.5, false);
        try (ShellToolProvider provider = new ShellToolProvider(registry, new ObjectMapper(), sandbox)) {
            provider.register(tools);
            String command = "cat input.txt && touch created.txt && "
                    + "if env | grep -q '^ASTER_SANDBOX_TEST_SECRET='; then echo leaked; else echo clean; fi; "
                    + "if awk 'NR > 1 && $1 != \"lo\" { found=1 } END { exit found }' /proc/net/route "
                    + "&& awk '$NF != \"lo\" { found=1 } END { exit found }' /proc/net/ipv6_route; "
                    + "then echo isolated-network; else echo network-exposed; fi; "
                    + "if [ -e " + quotedOutside + " ]; then echo host-file-exposed; else echo host-file-hidden; fi";
            var arguments = new ObjectMapper().createObjectNode().put("command", command).put("timeoutSeconds", 5);
            String result = tools.executeApproved("shell_exec", arguments, null);
            var json = new ObjectMapper().readTree(result);
            assertEquals(0, json.path("exitCode").asInt());
            assertTrue(json.path("output").asText().contains("hello"));
            assertTrue(json.path("output").asText().contains("clean"));
            assertTrue(json.path("output").asText().contains("isolated-network"), result);
            assertTrue(json.path("output").asText().contains("host-file-hidden"));
            assertTrue(!json.path("output").asText().contains("leaked"));
            assertTrue(Files.exists(root.resolve("created.txt")));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void killedDockerCliDoesNotLeaveItsContainerRunning() throws Exception {
        Assumptions.assumeTrue(dockerAvailable(), "Docker daemon is not available");
        var sandbox = new DockerWorkspaceSandbox(
                "debian@sha256:09afc6087a444deec19abd798c3329eb75ced50e45e37455e4fe638ef4bc84db",
                "256m", 0.5, false);
        Process cli = sandbox.start(java.util.List.of("sh", "-c", "hostname; exec sleep 30"), root, root, null);
        String containerId;
        try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(cli.getInputStream()))) {
            containerId = reader.readLine();
            assertTrue(containerId != null && containerId.matches("[0-9a-f]{12}"), String.valueOf(containerId));
            cli.destroyForcibly();
            assertTrue(cli.waitFor(5, TimeUnit.SECONDS));
            boolean stopped = false;
            for (int attempt = 0; attempt < 50; attempt++) {
                Process inspect = new ProcessBuilder("docker", "inspect", "--format={{.State.Running}}", containerId)
                        .redirectErrorStream(true).start();
                String state = new String(inspect.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (inspect.waitFor() != 0 || "false".equals(state)) { stopped = true; break; }
                Thread.sleep(100);
            }
            assertTrue(stopped, "container continued after its Docker CLI exited");
        } finally {
            sandbox.terminate(cli);
        }
    }

    private static boolean dockerAvailable() {
        try {
            Process process = new ProcessBuilder("docker", "info").redirectErrorStream(true).start();
            return process.waitFor() == 0;
        } catch (Exception exception) {
            return false;
        }
    }
}
