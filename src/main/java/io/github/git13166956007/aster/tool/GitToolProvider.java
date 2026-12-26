package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Registers read-only Git tools bound to a workspace directory.
 * Tools: workspace_git_diff, workspace_git_status, workspace_git_log
 */
public final class GitToolProvider {
    private final WorkspaceRegistry workspaces;
    private final ObjectMapper objectMapper;
    private final SandboxedCommandRunner runner;

    public GitToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper, WorkspaceSandbox sandbox) {
        this.workspaces = workspaces;
        this.objectMapper = objectMapper;
        this.runner = new SandboxedCommandRunner(workspaces, sandbox);
    }

    public void register(ToolRegistry registry) {
        // --- workspace_git_status ---
        ObjectNode statusSchema = objectMapper.createObjectNode();
        statusSchema.put("type", "object");
        statusSchema.putObject("properties");
        statusSchema.putArray("required");

        registry.registerExternal(new ToolDefinition(
                "workspace_git_status",
                "Show the working tree status (git status --short). "
                        + "Returns modified, added, deleted, and untracked files in the active workspace.",
                statusSchema), arguments -> runGit("status", "--short"), "git", false);

        // --- workspace_git_diff ---
        ObjectNode diffSchema = objectMapper.createObjectNode();
        diffSchema.put("type", "object");
        ObjectNode diffProps = diffSchema.putObject("properties");
        ObjectNode stagedProp = diffProps.putObject("staged");
        stagedProp.put("type", "boolean");
        stagedProp.put("description", "Show staged changes instead of unstaged. Default false.");
        ObjectNode fileProp = diffProps.putObject("file");
        fileProp.put("type", "string");
        fileProp.put("description", "Optional: diff only this file or directory.");
        
        registry.registerExternal(new ToolDefinition(
                "workspace_git_diff",
                "Show changes in the working tree (git diff). "
                        + "Use staged=true for staged changes. "
                        + "Returns a unified diff up to 500 lines.",
                diffSchema), arguments -> {
            boolean staged = arguments.path("staged").asBoolean(false);
            String file = arguments.path("file").asText(null);
            List<String> args = new ArrayList<>();
            args.add("diff");
            if (staged) args.add("--staged");
            if (file != null && !file.isBlank()) {
                args.add("--");
                args.add(file);
            }
            return runGit(args.toArray(new String[0]));
        }, "git", false);

        // --- workspace_git_log ---
        ObjectNode logSchema = objectMapper.createObjectNode();
        logSchema.put("type", "object");
        ObjectNode logProps = logSchema.putObject("properties");
        ObjectNode countProp = logProps.putObject("count");
        countProp.put("type", "integer");
        countProp.put("description", "Number of recent commits (1-50, default 10).");
        
        registry.registerExternal(new ToolDefinition(
                "workspace_git_log",
                "Show recent commit history (git log --oneline). "
                        + "Returns one commit per line: hash message.",
                logSchema), arguments -> {
            int count = Math.max(1, Math.min(50, arguments.path("count").asInt(10)));
            return runGit("log", "--oneline", "-n", String.valueOf(count));
        }, "git", false);
    }

    private String runGit(String... args) {
        List<String> command = new ArrayList<>();
        command.add("git");
        for (String arg : args) command.add(arg);

        try {
            SandboxedCommandRunner.Result run = runner.run(command, 30, 1_000_000);
            if (run.timedOut()) return "error: git command timed out";
            String result = run.output().lines().limit(500).reduce((left, right) -> left + '\n' + right).orElse("")
                    .stripTrailing();
            return result.isEmpty() ? "(no output)" : result;
        } catch (Exception e) {
            return "error running git: " + e.getMessage();
        }
    }
}
