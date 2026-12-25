package io.github.git13166956007.aster.maintenance;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.Map;

/** Storage-usage inspection used by workspace capacity controls. */
public final class WorkspaceUsageService {
    private final WorkspaceRegistry workspaces;

    public WorkspaceUsageService(WorkspaceRegistry workspaces) {
        this.workspaces = workspaces;
    }

    public Map<String, Long> usage() throws Exception {
        Map<String, Long> result = new LinkedHashMap<String, Long>();
        for (WorkspaceProfile workspace : workspaces.list()) {
            result.put(workspace.id(), bytes(Path.of(workspace.directory())));
        }
        return result;
    }

    public long bytes(Path root) throws Exception {
        final long[] total = {0L};
        if (!Files.isDirectory(root)) return 0L;
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                total[0] = Math.addExact(total[0], attrs.size());
                return FileVisitResult.CONTINUE;
            }
        });
        return total[0];
    }
}
