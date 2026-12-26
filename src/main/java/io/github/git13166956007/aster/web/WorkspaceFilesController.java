package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.context.ProjectRulesLoader;
import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces")
public final class WorkspaceFilesController {
    private static final int MAX_DEPTH = 6;
    private static final int MAX_VISITED = 3000;
    private static final Set<String> SKIP_DIRS = Set.of(
            ".git", "node_modules", "build", "dist", ".gradle", "target", ".idea", ".aster", ".playwright-cli");
    private static final Set<String> SKIP_FILES = Set.of(
            ".aster-secret-key", ".aster-previous-secret-key", ".env", ".env.local");

    private final WorkspaceRegistry workspaceRegistry;

    public WorkspaceFilesController(WorkspaceRegistry workspaceRegistry) {
        this.workspaceRegistry = workspaceRegistry;
    }

    @GetMapping("/files")
    public List<String> listFiles(
            @RequestParam(value = "q", defaultValue = "") String query,
            @RequestParam(value = "workspaceId", required = false) String workspaceId,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        WorkspaceProfile profile;
        try {
            profile = workspaceId != null && !workspaceId.isBlank()
                    ? workspaceRegistry.requireAccessible(workspaceId.trim())
                    : workspaceRegistry.active();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
        if (profile == null || profile.directory() == null || profile.directory().isBlank()) {
            return List.of();
        }
        Path root = Path.of(profile.directory()).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            return List.of();
        }

        List<String> matches = new ArrayList<>();
        AtomicInteger visited = new AtomicInteger(0);
        try {
            Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (visited.incrementAndGet() > MAX_VISITED) {
                        return FileVisitResult.TERMINATE;
                    }
                    if (!dir.equals(root)) {
                        Path fileName = dir.getFileName();
                        if (fileName != null) {
                            String name = fileName.toString();
                            if (SKIP_DIRS.contains(name) || name.startsWith(".")) {
                                return FileVisitResult.SKIP_SUBTREE;
                            }
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (visited.incrementAndGet() > MAX_VISITED) {
                        return FileVisitResult.TERMINATE;
                    }
                    if (!attrs.isRegularFile()) {
                        return FileVisitResult.CONTINUE;
                    }
                    Path fileName = file.getFileName();
                    if (fileName != null) {
                        String name = fileName.toString();
                        String lower = name.toLowerCase(Locale.ROOT);
                        if (SKIP_FILES.contains(name)
                                || lower.endsWith("-secret-key")
                                || lower.endsWith(".pem")
                                || lower.endsWith(".key")) {
                            return FileVisitResult.CONTINUE;
                        }
                    }
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    if (needle.isEmpty() || rel.toLowerCase(Locale.ROOT).contains(needle)) {
                        matches.add(rel);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // Return partial matches if walk encounters an IO error.
        }
        Collections.sort(matches);
        return matches.size() > safeLimit ? List.copyOf(matches.subList(0, safeLimit)) : List.copyOf(matches);
    }

    @GetMapping("/rules")
    public List<ProjectRulesLoader.RuleEntry> listRules(
            @RequestParam(value = "workspaceId", required = false) String workspaceId) {
        WorkspaceProfile profile;
        try {
            profile = workspaceId != null && !workspaceId.isBlank()
                    ? workspaceRegistry.requireAccessible(workspaceId.trim())
                    : workspaceRegistry.active();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
        if (profile == null || profile.directory() == null || profile.directory().isBlank()) {
            return List.of();
        }
        return ProjectRulesLoader.discover(Path.of(profile.directory()).toAbsolutePath().normalize());
    }
}
