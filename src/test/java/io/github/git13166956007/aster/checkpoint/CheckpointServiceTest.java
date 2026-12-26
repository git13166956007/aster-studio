package io.github.git13166956007.aster.checkpoint;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.git13166956007.aster.security.InMemoryAuditLogger;
import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CheckpointServiceTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void recordsDiffAndRewindsModifiedAndCreatedFiles(@TempDir Path tempDir) throws Exception {
        TenantContext.set("tenant-a");
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                tempDir.toString(), 100000L, 100000L, true, 30, 100000L, java.util.Set.of());
        String wsId = workspaces.active().id();

        Path existing = tempDir.resolve("app.txt");
        Files.writeString(existing, "line1\nline2\n", StandardCharsets.UTF_8);
        Path created = tempDir.resolve("new.txt");

        CheckpointService service = new CheckpointService(new InMemoryCheckpointStore());

        var snap1 = service.captureBefore(tempDir, existing);
        Files.writeString(existing, "line1\nline2-updated\n", StandardCharsets.UTF_8);
        service.recordAfter("run-1", wsId, snap1);

        var snap2 = service.captureBefore(tempDir, created);
        Files.writeString(created, "brand new\n", StandardCharsets.UTF_8);
        service.recordAfter("run-1", wsId, snap2);

        List<CheckpointService.FileDiffView> diffs = service.diffForRun("run-1");
        assertThat(diffs).hasSize(2);
        assertThat(diffs.get(0).relativePath()).isEqualTo("app.txt");
        assertThat(diffs.get(0).unifiedDiff()).contains("- line2").contains("+ line2-updated");
        assertThat(diffs.get(1).relativePath()).isEqualTo("new.txt");
        assertThat(diffs.get(1).existedBefore()).isFalse();

        // Tenant B cannot see or rewind Tenant A's checkpoint.
        TenantContext.set("tenant-b");
        assertThat(service.diffForRun("run-1")).isEmpty();

        TenantContext.set("tenant-a");
        Map<String, Object> rewound = service.rewindRun("run-1", workspaces, new InMemoryAuditLogger(50));
        assertThat((List<?>) rewound.get("restoredFiles")).hasSize(1);
        assertThat((List<?>) rewound.get("deletedFiles")).hasSize(1);
        assertThat(Files.readString(existing)).isEqualTo("line1\nline2\n");
        assertThat(Files.exists(created)).isFalse();
    }

    @Test
    void rewindsSingleFileWithoutAffectingOthers(@TempDir Path tempDir) throws Exception {
        TenantContext.set("tenant-a");
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                tempDir.toString(), 100000L, 100000L, true, 30, 100000L, java.util.Set.of());
        String wsId = workspaces.active().id();

        Path fileA = tempDir.resolve("a.txt");
        Path fileB = tempDir.resolve("b.txt");
        Files.writeString(fileA, "orig-a\n", StandardCharsets.UTF_8);
        Files.writeString(fileB, "orig-b\n", StandardCharsets.UTF_8);

        CheckpointService service = new CheckpointService(new InMemoryCheckpointStore());

        var snapA = service.captureBefore(tempDir, fileA);
        Files.writeString(fileA, "mod-a\n", StandardCharsets.UTF_8);
        service.recordAfter("run-2", wsId, snapA);

        var snapB = service.captureBefore(tempDir, fileB);
        Files.writeString(fileB, "mod-b\n", StandardCharsets.UTF_8);
        service.recordAfter("run-2", wsId, snapB);

        Map<String, Object> result = service.rewindFile("run-2", "a.txt", workspaces, new InMemoryAuditLogger(50));
        assertThat((List<?>) result.get("restoredFiles")).hasSize(1);
        assertThat(Files.readString(fileA)).isEqualTo("orig-a\n");
        assertThat(Files.readString(fileB)).isEqualTo("mod-b\n");
    }
}
