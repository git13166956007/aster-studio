package io.github.git13166956007.aster.tool;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import io.github.git13166956007.aster.checkpoint.CheckpointService;
import io.github.git13166956007.aster.hook.HookDecision;
import io.github.git13166956007.aster.hook.HookEngine;
import io.github.git13166956007.aster.hook.HookEvent;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Path;

public final class ToolRegistry {
    private final Map<String, RegisteredTool> tools = new LinkedHashMap<String, RegisteredTool>();
    private final ToolProfileStore profiles;
    private final ToolExecutionListener listener;
    private volatile HookEngine hookEngine;
    private volatile CheckpointService checkpointService;
    private volatile WorkspaceRegistry workspaceRegistry;

    public void setHookEngine(HookEngine hookEngine) {
        this.hookEngine = hookEngine;
    }

    public void setCheckpointService(CheckpointService checkpointService, WorkspaceRegistry workspaceRegistry) {
        this.checkpointService = checkpointService;
        this.workspaceRegistry = workspaceRegistry;
    }

    public ToolRegistry() {
        this(null, null);
    }

    public ToolRegistry(ToolProfileStore profiles) {
        this(profiles, null);
    }

    public ToolRegistry(ToolProfileStore profiles, ToolExecutionListener listener) {
        this.profiles = profiles;
        this.listener = listener;
        if (profiles != null) {
            try {
                for (ToolProfileData profile : profiles.list()) {
                    register(new ToolDefinition(profile.name(), profile.description(), profile.parameters()),
                            new FixedResultHandler(profile.result()), "custom", true);
                    tools.get(profile.name()).enabled = profile.enabled();
                    tools.get(profile.name()).approvalRequired = profile.approvalRequired();
                }
            } catch (Exception exception) {
                throw new IllegalStateException("failed to load custom tool profiles", exception);
            }
        }
    }

    public synchronized void register(ToolDefinition definition, ToolHandler handler) {
        register(definition, handler, "builtin", false);
    }

    public synchronized void registerCustom(ToolDefinition definition, String result) {
        registerCustom(definition, result, false);
    }

    public synchronized void registerCustom(ToolDefinition definition, String result, boolean approvalRequired) {
        if (definition.description().trim().isEmpty()) {
            throw new IllegalArgumentException("custom tool description must not be blank");
        }
        if (result == null) {
            throw new IllegalArgumentException("custom tool result must not be null");
        }
        register(definition, new FixedResultHandler(result), "custom", true);
        RegisteredTool tool = tools.get(definition.name());
        tool.approvalRequired = approvalRequired;
        persistCustom(definition, result, true, approvalRequired);
    }

    public synchronized void registerExternal(ToolDefinition definition, ToolHandler handler, String source) {
        registerExternal(definition, handler, source, true);
    }

    public synchronized void registerExternal(ToolDefinition definition, ToolHandler handler, String source,
                                              boolean approvalRequired) {
        if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("source must not be blank");
        register(definition, handler, source.trim(), true);
        tools.get(definition.name()).approvalRequired = approvalRequired;
    }

    private void register(ToolDefinition definition, ToolHandler handler, String source, boolean removable) {
        if (!definition.name().matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("tool name must match [A-Za-z0-9_-]{1,64}");
        }
        if (tools.containsKey(definition.name())) {
            throw new IllegalArgumentException("duplicate tool: " + definition.name());
        }
        tools.put(definition.name(), new RegisteredTool(definition, handler, source, removable));
    }

    public synchronized List<ToolDefinition> definitions() {
        return definitions(null);
    }

    public synchronized List<ToolDefinition> definitions(Set<String> allowedNames) {
        List<ToolDefinition> definitions = new ArrayList<ToolDefinition>();
        for (RegisteredTool tool : tools.values()) {
            if (tool.enabled && (allowedNames == null || allowedNames.contains(tool.definition.name()))) {
                definitions.add(tool.definition);
            }
        }
        return definitions;
    }

    /** Tools that are safe to expose while an agent is inspecting a project plan. */
    public synchronized List<ToolDefinition> planningDefinitions(Set<String> allowedNames) {
        List<ToolDefinition> definitions = new ArrayList<ToolDefinition>();
        for (RegisteredTool tool : tools.values()) {
            if (tool.enabled && planningSafe(tool.definition.name())
                    && (allowedNames == null || allowedNames.contains(tool.definition.name()))) {
                definitions.add(tool.definition);
            }
        }
        return definitions;
    }

    public synchronized boolean isPlanningSafe(String name) {
        return planningSafe(name);
    }

    private static boolean planningSafe(String name) {
        return "time_now".equals(name)
                || "ask_user".equals(name)
                || "workspace_list_files".equals(name)
                || "workspace_read_file".equals(name);
    }

    public synchronized List<ToolInfo> list() {
        List<ToolInfo> result = new ArrayList<ToolInfo>();
        for (RegisteredTool tool : tools.values()) {
            result.add(new ToolInfo(tool.definition.name(), tool.definition.description(),
                    tool.definition.parameters(), tool.enabled, tool.source, tool.removable, tool.approvalRequired,
                    tool.fixedResult));
        }
        return result;
    }

    public synchronized boolean remove(String name) {
        RegisteredTool tool = tools.get(name);
        if (tool == null || !tool.removable) return false;
        tools.remove(name);
        deleteProfile(name);
        return true;
    }

    public synchronized int removeBySource(String source) {
        int removed = 0;
        var iterator = tools.entrySet().iterator();
        while (iterator.hasNext()) {
            RegisteredTool tool = iterator.next().getValue();
            if (tool.removable && tool.source.equals(source)) {
                iterator.remove();
                removed++;
            }
        }
        return removed;
    }

    public synchronized boolean setEnabled(String name, boolean enabled) {
        RegisteredTool tool = tools.get(name);
        if (tool == null) return false;
        tool.enabled = enabled;
        if (tool.removable && "custom".equals(tool.source)) {
            persistCustom(tool.definition, tool.fixedResult, enabled, tool.approvalRequired);
        }
        return true;
    }

    public synchronized boolean setApprovalRequired(String name, boolean required) {
        RegisteredTool tool = tools.get(name);
        if (tool == null) return false;
        tool.approvalRequired = required;
        if (tool.removable && "custom".equals(tool.source)) {
            persistCustom(tool.definition, tool.fixedResult, tool.enabled, required);
        }
        return true;
    }

    /** Replaces the editable metadata of a custom fixed-result tool. */
    public synchronized boolean updateCustom(String name, String description, ObjectNode parameters, String result,
                                             Boolean enabled, Boolean approvalRequired) {
        RegisteredTool tool = tools.get(name);
        if (tool == null || !tool.removable || !"custom".equals(tool.source)) return false;
        String nextDescription = description == null ? tool.definition.description() : description.trim();
        if (nextDescription.isEmpty()) throw new IllegalArgumentException("custom tool description must not be blank");
        ObjectNode nextParameters = parameters == null ? tool.definition.parameters() : parameters;
        if (nextParameters == null || !nextParameters.isObject()) {
            throw new IllegalArgumentException("parameters must be a JSON object");
        }
        String nextResult = result == null ? tool.fixedResult : result;
        if (nextResult == null) throw new IllegalArgumentException("custom tool result must not be null");
        ToolDefinition nextDefinition = new ToolDefinition(name, nextDescription, nextParameters);
        boolean nextEnabled = enabled == null ? tool.enabled : enabled;
        boolean nextApproval = approvalRequired == null ? tool.approvalRequired : approvalRequired;
        persistCustom(nextDefinition, nextResult, nextEnabled, nextApproval);
        tools.put(name, new RegisteredTool(nextDefinition, new FixedResultHandler(nextResult), "custom", true,
                nextEnabled, nextApproval, nextResult));
        return true;
    }

    public synchronized boolean requiresApproval(String name) {
        RegisteredTool tool = tools.get(name);
        return tool != null && tool.approvalRequired;
    }

    /** Conservative heuristic for operations that can affect external systems or data. */
    public synchronized boolean isRisky(String name, JsonNode arguments) {
        RegisteredTool tool = tools.get(name);
        if (tool == null) return true;
        String value = (tool.source + " " + name).toLowerCase(Locale.ROOT);
        if (value.startsWith("mcp:") || value.contains("file") || value.contains("workspace")
                || value.contains("process") || value.contains("shell") || value.contains("exec")
                || value.contains("http") || value.contains("web") || value.contains("browser")
                || value.contains("search") || value.contains("map") || value.contains("write")
                || value.contains("delete") || value.contains("remove")) return true;
        return arguments != null && containsRiskyField(arguments);
    }

    private static boolean containsRiskyField(JsonNode node) {
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                String key = entry.getKey().toLowerCase(Locale.ROOT);
                if (key.contains("path") || key.contains("url") || key.contains("uri")
                        || key.contains("command") || key.contains("query") || key.contains("write")
                        || key.contains("delete")) return true;
                if (containsRiskyField(entry.getValue())) return true;
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) if (containsRiskyField(item)) return true;
        }
        return false;
    }

    public String execute(String name, JsonNode arguments) throws Exception {
        return execute(name, arguments, null);
    }

    public String execute(String name, JsonNode arguments, Set<String> allowedNames) throws Exception {
        return execute(name, arguments, allowedNames, false);
    }

    public String executeApproved(String name, JsonNode arguments, Set<String> allowedNames) throws Exception {
        return execute(name, arguments, allowedNames, true);
    }

    public void validateArguments(String name, JsonNode arguments, Set<String> allowedNames) {
        ToolDefinition definition;
        synchronized (this) {
            if (allowedNames != null && !allowedNames.contains(name)) {
                throw new IllegalStateException("tool is not allowed for this agent: " + name);
            }
            RegisteredTool tool = tools.get(name);
            if (tool == null) throw new IllegalArgumentException("unknown tool: " + name);
            definition = tool.definition;
        }
        ToolSchemaValidator.validate(definition.parameters(), arguments);
    }

    private String execute(String name, JsonNode arguments, Set<String> allowedNames, boolean approvalGranted) throws Exception {
        ToolHandler handler;
        ToolDefinition definition;
        boolean approvalRequired = false;
        synchronized (this) {
            if (allowedNames != null && !allowedNames.contains(name)) {
                throw new IllegalStateException("tool is not allowed for this agent: " + name);
            }
            RegisteredTool tool = tools.get(name);
            if (tool == null) {
                notifyDenied(name, arguments, "unknown tool");
                throw new IllegalArgumentException("unknown tool: " + name);
            }
            if (!tool.enabled) throw new IllegalStateException("tool is disabled: " + name);
            approvalRequired = tool.approvalRequired;
            if (approvalRequired && !approvalGranted) {
                notifyApprovalRequired(name, arguments);
                throw new ToolApprovalRequiredException(name);
            }
            handler = tool.handler;
            definition = tool.definition;
        }
        ToolSchemaValidator.validate(definition.parameters(), arguments);
        HookEngine hooks = this.hookEngine;
        if (hooks != null) {
            HookDecision pre = hooks.evaluate(HookEvent.PRE_TOOL_USE, name, arguments);
            if (pre.blocked()) {
                notifyDenied(name, arguments, pre.reason());
                throw new SecurityException(pre.reason());
            }
        }
        // Tool code is external work. Do not hold the registry lock while it runs.
        CheckpointService.Snapshot beforeSnapshot = captureCheckpointBefore(name, arguments);
        try {
            String result = handler.execute(arguments);
            if (beforeSnapshot != null) {
                ToolExecutionContext.Context ctx = ToolExecutionContext.current();
                checkpointService.recordAfter(ctx.runId(), ctx.workspaceId(), beforeSnapshot);
            }
            if (hooks != null) hooks.evaluate(HookEvent.POST_TOOL_USE, name, arguments);
            notifyAllowed(name, arguments);
            ToolExecutionContext.Context ctx = ToolExecutionContext.current();
            Path outputDir = resolveToolOutputDir(ctx);
            return ToolOutputOffloader.offloadIfLarge(name, result, outputDir, ctx == null ? null : ctx.runId());
        } catch (Exception exception) {
            notifyFailed(name, arguments, exception.getMessage());
            throw exception;
        }
    }

    private Path resolveToolOutputDir(ToolExecutionContext.Context ctx) {
        WorkspaceRegistry wsRegistry = this.workspaceRegistry;
        if (wsRegistry == null) return null;
        try {
            var ws = ctx != null && ctx.workspaceId() != null ? wsRegistry.find(ctx.workspaceId()) : wsRegistry.active();
            if (ws != null && ws.directory() != null && !ws.directory().isBlank()) {
                return Path.of(ws.directory()).resolve(".aster").resolve("tool-outputs");
            }
        } catch (Exception ignored) {
            // Fall back to temp directory in offloader.
        }
        return null;
    }

    private CheckpointService.Snapshot captureCheckpointBefore(String toolName, JsonNode arguments) {
        CheckpointService cp = this.checkpointService;
        WorkspaceRegistry wsRegistry = this.workspaceRegistry;
        if (cp == null || wsRegistry == null || arguments == null) return null;
        if (!"workspace_write_file".equals(toolName) && !"patch_apply".equals(toolName)) return null;
        ToolExecutionContext.Context ctx = ToolExecutionContext.current();
        if (ctx == null || ctx.runId() == null || ctx.runId().isBlank()) return null;
        String relPath = arguments.path("path").asText(null);
        if (relPath == null || relPath.isBlank()) return null;
        try {
            var ws = ctx.workspaceId() != null ? wsRegistry.find(ctx.workspaceId()) : wsRegistry.active();
            if (ws == null || ws.directory() == null || ws.directory().isBlank()) return null;
            Path root = Path.of(ws.directory());
            Path target = root.resolve(relPath).normalize();
            return cp.captureBefore(root, target);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void notifyAllowed(String name, JsonNode arguments) {
        if (listener != null) listener.onAllowed(SecurityContext.get(), name, arguments);
    }

    private void notifyDenied(String name, JsonNode arguments, String reason) {
        if (listener != null) listener.onDenied(SecurityContext.get(), name, arguments, reason);
    }

    private void notifyApprovalRequired(String name, JsonNode arguments) {
        if (listener != null) listener.onApprovalRequired(SecurityContext.get(), name, arguments);
    }

    private void notifyFailed(String name, JsonNode arguments, String reason) {
        if (listener != null) listener.onFailed(SecurityContext.get(), name, arguments, reason);
    }

    private static final class RegisteredTool {
        private final ToolDefinition definition;
        private final ToolHandler handler;
        private final String source;
        private final boolean removable;
        private boolean enabled = true;
        private boolean approvalRequired;
        private final String fixedResult;

        private RegisteredTool(ToolDefinition definition, ToolHandler handler, String source, boolean removable) {
            this.definition = definition;
            this.handler = handler;
            this.source = source;
            this.removable = removable;
            this.fixedResult = handler instanceof FixedResultHandler fixed ? fixed.result : null;
        }

        private RegisteredTool(ToolDefinition definition, ToolHandler handler, String source, boolean removable,
                               boolean enabled, boolean approvalRequired, String fixedResult) {
            this.definition = definition;
            this.handler = handler;
            this.source = source;
            this.removable = removable;
            this.enabled = enabled;
            this.approvalRequired = approvalRequired;
            this.fixedResult = fixedResult;
        }
    }

    private void persistCustom(ToolDefinition definition, String result, boolean enabled, boolean approvalRequired) {
        if (profiles == null) return;
        try {
            profiles.save(new ToolProfileData(definition.name(), definition.description(), definition.parameters(), result,
                    enabled, approvalRequired));
        } catch (Exception exception) {
            tools.remove(definition.name());
            throw new IllegalStateException("failed to persist custom tool", exception);
        }
    }

    private void deleteProfile(String name) {
        if (profiles == null) return;
        try {
            profiles.delete(name);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to delete custom tool profile", exception);
        }
    }

    private static final class FixedResultHandler implements ToolHandler {
        private final String result;

        private FixedResultHandler(String result) {
            this.result = result;
        }

        @Override
        public String execute(JsonNode arguments) {
            return result;
        }
    }
}
