package io.github.git13166956007.aster.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorktreeServiceTest {
    @Test
    void createsDiffsAndRemovesGitWorktree(@TempDir Path tempDir) throws Exception {
        exec(tempDir, "git", "init");
        exec(tempDir, "git", "config", "user.email", "test@example.com");
        exec(tempDir, "git", "config", "user.name", "Test User");
        Files.writeString(tempDir.resolve("README.md"), "hello\n", StandardCharsets.UTF_8);
        exec(tempDir, "git", "add", ".");
        exec(tempDir, "git", "commit", "-m", "init");

        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                tempDir.toString(), 100000L, 100000L, true, 30, 100000L, java.util.Set.of());
        String wsId = registry.active().id();
        WorktreeService service = new WorktreeService(registry);

        WorktreeService.WorktreeInfo created = service.create(wsId, "task-1");
        assertThat(Files.isDirectory(Path.of(created.path()))).isTrue();
        List<WorktreeService.WorktreeInfo> listed = service.list(wsId);
        assertThat(listed.size()).isGreaterThanOrEqualTo(2);

        Files.writeString(Path.of(created.path()).resolve("README.md"), "hello world\n", StandardCharsets.UTF_8);
        String diff = service.diff(wsId, "task-1");
        assertThat(diff).contains("-hello").contains("+hello world");

        service.remove(wsId, "task-1", true);
        assertThat(Files.exists(Path.of(created.path()))).isFalse();
    }

    private static void exec(Path cwd, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) throw new IllegalStateException("command failed: " + out);
    }
}
