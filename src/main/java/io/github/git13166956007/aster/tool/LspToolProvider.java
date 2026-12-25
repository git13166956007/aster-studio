package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public final class LspToolProvider {
    private final WorkspaceRegistry workspaces;
    private final ObjectMapper mapper;
    private final SandboxedCommandRunner runner;

    public LspToolProvider(WorkspaceRegistry workspaces, ObjectMapper mapper, WorkspaceSandbox sandbox) {
        this.workspaces = workspaces; this.mapper = mapper;
        this.runner = new SandboxedCommandRunner(workspaces, sandbox);
    }

    public void register(ToolRegistry registry) {
        ObjectNode diagSchema = mapper.createObjectNode();
        diagSchema.put("type", "object");
        ObjectNode fileP = diagSchema.putObject("file");
        fileP.put("type", "string"); fileP.put("description", "File path relative to workspace root.");
                diagSchema.putArray("required").add("file");

        registry.registerExternal(new ToolDefinition("lsp_diagnostics",
                "Read compiler/linter diagnostics for a file by running available CLI tools "
                + "(javac for .java, tsc for .ts, eslint for .js/.ts, shellcheck for .sh, "
                + "and other supported command-line tools). Returns line-numbered diagnostics.",
                diagSchema), args -> {
            String file = args.path("file").asText();
            if (file == null || file.isBlank()) return "error: file required";
            return runDiagnostics(file);
        }, "lsp", false);

        ObjectNode symbolSchema = mapper.createObjectNode();
        symbolSchema.put("type", "object");
        ObjectNode qP = symbolSchema.putObject("query");
        qP.put("type", "string"); qP.put("description", "Symbol or pattern to search for.");
        ObjectNode patP = symbolSchema.putObject("filePattern");
        patP.put("type", "string"); patP.put("description", "File glob pattern (e.g. *.java).");
                symbolSchema.putArray("required").add("query");

        registry.registerExternal(new ToolDefinition("lsp_references",
                "Find references to a symbol across the workspace using grep-based search. "
                + "Returns file:line:content matches.", symbolSchema), args -> {
            String query = args.path("query").asText();
            if (query == null || query.isBlank()) return "error: query required";
            String filePat = args.path("filePattern").asText("*");
            return findReferences(query, filePat);
        }, "lsp", false);
    }

    private String runDiagnostics(String file) {
        WorkspaceProfile active = workspaces.current();
        if (active == null) return "error: no active workspace";
        Path root = Path.of(active.directory()).toAbsolutePath().normalize();
        Path target = root.resolve(file).normalize();
        if (!target.startsWith(root)) return "error: path escapes workspace";
        if (!java.nio.file.Files.exists(target)) return "error: file not found: " + file;

        String fileName = target.getFileName().toString();
        String[] cmd = diagnosticCommand(fileName);
        if (cmd == null) return "diagnostic error: unsupported file type: " + file;
        try {
            List<String> command = new ArrayList<>(List.of(cmd));
            command.add("/workspace/" + file.replace('\\', '/'));
            SandboxedCommandRunner.Result run = runner.run(command, 30, 1_000_000);
            String result = run.output().lines().limit(100).reduce((left, right) -> left + '\n' + right)
                    .orElse("").stripTrailing();
            if (run.timedOut()) return "diagnostic error: command timed out";
            if (run.exitCode() != 0 && result.isEmpty()) {
                return "diagnostic error: command exited with code " + run.exitCode();
            }
            return result.isEmpty() ? "No diagnostics found for " + file : result;
        } catch (Exception e) {
            return "diagnostic error: " + e.getMessage();
        }
    }

    private String[] diagnosticCommand(String fileName) {
        if (fileName.endsWith(".java")) return new String[]{"javac", "-proc:none", "-d", "/tmp", "-Xlint:all"};
        if (fileName.endsWith(".ts") || fileName.endsWith(".tsx")) return new String[]{"npx", "tsc", "--noEmit"};
        if (fileName.endsWith(".js") || fileName.endsWith(".jsx")) return new String[]{"npx", "eslint"};
        if (fileName.endsWith(".sh")) return new String[]{"shellcheck"};
        if (fileName.endsWith(".py")) return new String[]{"python3", "-X", "pycache_prefix=/tmp/pycache", "-m", "py_compile"};
        if (fileName.endsWith(".rs")) return new String[]{"rustc", "--check"};
        if (fileName.endsWith(".go")) return new String[]{"go", "vet"};
        return null;
    }

    private String findReferences(String query, String filePattern) {
        WorkspaceProfile active = workspaces.current();
        if (active == null) return "error: no active workspace";
        try {
            List<String> cmd = new ArrayList<>(List.of("grep", "-rn", "-I", "--include=" + filePattern, "--", query, "."));
            SandboxedCommandRunner.Result run = runner.run(cmd, 15, 1_000_000);
            String result = run.output().lines().limit(100).reduce((left, right) -> left + '\n' + right)
                    .orElse("").stripTrailing();
            if (run.timedOut()) return "reference search error: command timed out";
            if (run.exitCode() > 1) return "reference search error: "
                    + (result.isEmpty() ? "command exited with code " + run.exitCode() : result);
            return result.isEmpty() ? "No references found for: " + query : result;
        } catch (Exception e) {
            return "reference search error: " + e.getMessage();
        }
    }
}
