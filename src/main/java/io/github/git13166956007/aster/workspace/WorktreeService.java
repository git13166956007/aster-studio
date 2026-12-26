package io.github.git13166956007.aster.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Manages isolated Git worktrees inside a workspace for concurrent Build/Plan tasks. */
public final class WorktreeService {
    private final WorkspaceRegistry workspaces;

    public WorktreeService(WorkspaceRegistry workspaces) {
        this.workspaces = workspaces;
    }

    public List<WorktreeInfo> list(String workspaceId) throws IOException, InterruptedException {
        Path root = resolveRoot(workspaceId);
        String output = runGit(root, "worktree", "list", "--porcelain");
        List<WorktreeInfo> result = new ArrayList<>();
        String currentPath = null;
        String currentHead = null;
        String currentBranch = null;
        for (String line : output.split("\\r?\\n")) {
            if (line.startsWith("worktree ")) {
                if (currentPath != null) {
                    result.add(new WorktreeInfo(currentPath, currentHead, currentBranch));
                }
                currentPath = line.substring(9).trim();
                currentHead = null;
                currentBranch = null;
            } else if (line.startsWith("HEAD ")) {
                currentHead = line.substring(5).trim();
            } else if (line.startsWith("branch ")) {
                currentBranch = line.substring(7).trim();
            }
        }
        if (currentPath != null) {
            result.add(new WorktreeInfo(currentPath, currentHead, currentBranch));
        }
        return List.copyOf(result);
    }

    public WorktreeInfo create(String workspaceId, String taskName) throws IOException, InterruptedException {
        String safeName = validateTaskName(taskName);
        Path root = resolveRoot(workspaceId);
        Path worktreeRoot = root.resolve(".aster").resolve("worktrees");
        Files.createDirectories(worktreeRoot);
        Path target = worktreeRoot.resolve(safeName).normalize();
        if (!target.startsWith(worktreeRoot)) {
            throw new IllegalArgumentException("invalid worktree task name");
        }
        String branch = "aster/" + safeName;
        runGit(root, "worktree", "add", "-b", branch, target.toString());
        return new WorktreeInfo(target.toString(), null, "refs/heads/" + branch);
    }

    public String diff(String workspaceId, String taskName) throws IOException, InterruptedException {
        String safeName = validateTaskName(taskName);
        Path root = resolveRoot(workspaceId);
        Path target = root.resolve(".aster").resolve("worktrees").resolve(safeName).normalize();
        if (!Files.isDirectory(target)) {
            throw new IllegalArgumentException("unknown worktree: " + safeName);
        }
        return runGit(target, "diff", "HEAD");
    }

    public void remove(String workspaceId, String taskName, boolean deleteBranch)
            throws IOException, InterruptedException {
        String safeName = validateTaskName(taskName);
        Path root = resolveRoot(workspaceId);
        Path target = root.resolve(".aster").resolve("worktrees").resolve(safeName).normalize();
        runGit(root, "worktree", "remove", "--force", target.toString());
        if (deleteBranch) {
            try {
                runGit(root, "branch", "-D", "aster/" + safeName);
            } catch (IllegalStateException ignored) {
                // Branch may already have been deleted or merged externally.
            }
        }
    }

    private Path resolveRoot(String workspaceId) {
        var ws = workspaces.find(workspaceId);
        if (ws == null || ws.directory() == null || ws.directory().isBlank()) {
            throw new IllegalArgumentException("unknown workspace: " + workspaceId);
        }
        return Path.of(ws.directory()).toAbsolutePath().normalize();
    }

    private static String validateTaskName(String taskName) {
        if (taskName == null || !taskName.matches("[A-Za-z0-9._-]{1,48}")) {
            throw new IllegalArgumentException("taskName must match [A-Za-z0-9._-]{1,48}");
        }
        return taskName;
    }

    private static String runGit(Path cwd, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        Process process = new ProcessBuilder(cmd)
                .directory(cwd.toFile())
                .redirectErrorStream(true)
                .start();
        byte[] bytes = process.getInputStream().readAllBytes();
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new IllegalStateException("git command timed out");
        }
        String output = new String(bytes, StandardCharsets.UTF_8);
        if (process.exitValue() != 0) {
            throw new IllegalStateException("git command failed: " + output.trim());
        }
        return output;
    }

    public record WorktreeInfo(String path, String head, String branch) {}
}
