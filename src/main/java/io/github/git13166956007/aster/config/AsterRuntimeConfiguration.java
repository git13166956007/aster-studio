package io.github.git13166956007.aster.config;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.github.git13166956007.aster.agent.AgentLoop;
import io.github.git13166956007.aster.agent.AgentContinuationStore;
import io.github.git13166956007.aster.agent.AgentProfileRegistry;
import io.github.git13166956007.aster.agent.AgentProfileStore;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.context.ContextManager;
import io.github.git13166956007.aster.context.ConversationStore;
import io.github.git13166956007.aster.context.InMemoryConversationStore;
import io.github.git13166956007.aster.context.MariaDbConversationStore;
import io.github.git13166956007.aster.agent.InMemoryAgentProfileStore;
import io.github.git13166956007.aster.agent.InMemoryAgentContinuationStore;
import io.github.git13166956007.aster.agent.MariaDbAgentContinuationStore;
import io.github.git13166956007.aster.agent.MariaDbAgentProfileStore;
import io.github.git13166956007.aster.agent.InMemorySubAgentProfileStore;
import io.github.git13166956007.aster.agent.MariaDbSubAgentProfileStore;
import io.github.git13166956007.aster.agent.SubAgentProfileRegistry;
import io.github.git13166956007.aster.agent.SubAgentProfileStore;
import io.github.git13166956007.aster.agent.SubAgentRunner;
import io.github.git13166956007.aster.agent.SubAgentProviderRegistry;
import io.github.git13166956007.aster.agent.SubAgentSessionStore;
import io.github.git13166956007.aster.agent.InMemorySubAgentSessionStore;
import io.github.git13166956007.aster.agent.MariaDbSubAgentSessionStore;
import io.github.git13166956007.aster.agent.SubAgentSessionManager;
import io.github.git13166956007.aster.agent.AgentRunRecovery;
import io.github.git13166956007.aster.core.AsterRuntime;
import io.github.git13166956007.aster.core.RuntimeServices;
import io.github.git13166956007.aster.mcp.McpServerRegistry;
import io.github.git13166956007.aster.mcp.McpClientManager;
import io.github.git13166956007.aster.mcp.InMemoryMcpServerStore;
import io.github.git13166956007.aster.mcp.MariaDbMcpServerStore;
import io.github.git13166956007.aster.mcp.InMemoryMcpHealthStore;
import io.github.git13166956007.aster.mcp.MariaDbMcpHealthStore;
import io.github.git13166956007.aster.mcp.McpHealthStore;
import io.github.git13166956007.aster.mcp.McpServerStore;
import io.github.git13166956007.aster.mcp.InMemoryMcpResourceSubscriptionStore;
import io.github.git13166956007.aster.mcp.MariaDbMcpResourceSubscriptionStore;
import io.github.git13166956007.aster.mcp.McpResourceSubscriptionStore;
import io.github.git13166956007.aster.memory.InMemoryMemoryStore;
import io.github.git13166956007.aster.memory.MariaDbMemoryStore;
import io.github.git13166956007.aster.memory.MemoryManager;
import io.github.git13166956007.aster.memory.MemoryStore;
import io.github.git13166956007.aster.memory.WorkspaceMemoryDocument;
import io.github.git13166956007.aster.memory.WorkspaceMemoryToolProvider;
import io.github.git13166956007.aster.memory.WorkspaceMemorySearchTool;
import io.github.git13166956007.aster.memory.WorkspaceMemoryAudit;
import io.github.git13166956007.aster.memory.UserMemoryDocument;
import io.github.git13166956007.aster.memory.MemorySyncOutbox;
import io.github.git13166956007.aster.maintenance.RetentionService;
import io.github.git13166956007.aster.maintenance.WorkspaceUsageService;
import io.github.git13166956007.aster.maintenance.WorkspaceQuotaGuard;
import io.github.git13166956007.aster.maintenance.FileRetentionService;
import io.github.git13166956007.aster.run.InMemoryRunStore;
import io.github.git13166956007.aster.run.MariaDbRunStore;
import io.github.git13166956007.aster.run.RunManager;
import io.github.git13166956007.aster.run.ChatTurnManager;
import io.github.git13166956007.aster.run.RunSnapshotService;
import io.github.git13166956007.aster.run.InMemoryChatTurnStore;
import io.github.git13166956007.aster.run.MariaDbChatTurnStore;
import io.github.git13166956007.aster.run.RunStore;
import io.github.git13166956007.aster.skill.SkillRegistry;
import io.github.git13166956007.aster.skill.InMemorySkillStateStore;
import io.github.git13166956007.aster.skill.MariaDbSkillStateStore;
import io.github.git13166956007.aster.skill.SkillStateStore;
import io.github.git13166956007.aster.model.InMemoryModelProfileStore;
import io.github.git13166956007.aster.model.MariaDbModelProfileStore;
import io.github.git13166956007.aster.model.MariaDbModelHealthStore;
import io.github.git13166956007.aster.model.InMemoryModelHealthStore;
import io.github.git13166956007.aster.model.MariaDbModelUsageStore;
import io.github.git13166956007.aster.model.InMemoryModelUsageStore;
import io.github.git13166956007.aster.model.ModelHealthStore;
import io.github.git13166956007.aster.model.ModelUsageStore;
import io.github.git13166956007.aster.model.ModelProfileStore;
import io.github.git13166956007.aster.model.ModelRegistry;
import io.github.git13166956007.aster.model.ModelRouter;
import io.github.git13166956007.aster.plan.InMemoryPlanStore;
import io.github.git13166956007.aster.plan.MariaDbPlanStore;
import io.github.git13166956007.aster.plan.PlanExecutor;
import io.github.git13166956007.aster.plan.AdaptivePlanService;
import io.github.git13166956007.aster.plan.PlanRegistry;
import io.github.git13166956007.aster.plan.PlanStore;
import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import io.github.git13166956007.aster.tool.InMemoryToolProfileStore;
import io.github.git13166956007.aster.tool.MariaDbToolProfileStore;
import io.github.git13166956007.aster.tool.ToolProfileStore;
import io.github.git13166956007.aster.plugin.AsterServices;
import io.github.git13166956007.aster.core.scope.Scope;
import io.github.git13166956007.aster.event.MariaDbEventJournal;
import io.github.git13166956007.aster.tool.WorkspaceToolProvider;
import io.github.git13166956007.aster.tool.WorkspaceProcessToolProvider;
import io.github.git13166956007.aster.tool.WorkspaceSandbox;
import io.github.git13166956007.aster.tool.ContextSourceToolProvider;
import io.github.git13166956007.aster.tool.SearchToolProvider;
import io.github.git13166956007.aster.tool.GitToolProvider;
import io.github.git13166956007.aster.tool.HttpFetchToolProvider;
import io.github.git13166956007.aster.tool.PatchToolProvider;
import io.github.git13166956007.aster.tool.WebSearchToolProvider;
import io.github.git13166956007.aster.tool.TodoToolProvider;
import io.github.git13166956007.aster.todo.TodoStore;
import io.github.git13166956007.aster.todo.InMemoryTodoStore;
import io.github.git13166956007.aster.todo.MariaDbTodoStore;
import io.github.git13166956007.aster.tool.ShellToolProvider;
import io.github.git13166956007.aster.tool.LspToolProvider;
import io.github.git13166956007.aster.team.TeamManager;
import io.github.git13166956007.aster.observability.TraceFilter;
import io.github.git13166956007.aster.observability.RunMetrics;
import io.github.git13166956007.aster.event.DeadLetterQueue;
import io.github.git13166956007.aster.model.ModelConnectionPool;
import io.github.git13166956007.aster.model.ExactTokenizer;
import io.github.git13166956007.aster.tool.ToolExecutionListener;
import io.github.git13166956007.aster.tool.DockerWorkspaceSandbox;
import io.github.git13166956007.aster.tool.HostWorkspaceSandbox;
import io.github.git13166956007.aster.tool.WorkspaceSandbox;
import io.github.git13166956007.aster.security.PermissionPolicyEngine;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.AwsSecretsManagerKeyResolver;
import io.github.git13166956007.aster.security.MasterKeyResolver;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.MariaDbWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import io.github.git13166956007.aster.workspace.WorkspaceStore;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AsterRuntimeConfiguration {
    @Bean(destroyMethod = "close")
    public AsterRuntime asterRuntime(ToolRegistry toolRegistry, ModelRegistry modelRegistry,
                                McpServerRegistry mcpServerRegistry, SkillRegistry skillRegistry,
                                AgentProfileRegistry agentProfileRegistry,
                                SubAgentProfileRegistry subAgentProfileRegistry, MemoryManager memoryManager,
                                WorkspaceMemoryDocument workspaceMemoryDocument,
                                UserMemoryDocument userMemoryDocument,
                                ContextManager contextManager, RunManager runManager, WorkspaceRegistry workspaces,
                                ConversationStore conversationStore, AgentLoop agentLoop, ChatModel chatModel,
                                AgentContinuationStore continuations, Scope runtimeScope, Environment environment) {
        boolean persistenceEnabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        AsterRuntime runtime = new AsterRuntime(runtimeScope, persistenceEnabled
                ? new MariaDbEventJournal(environment.getProperty("aster.persistence.jdbc-url"),
                        environment.getProperty("aster.persistence.username"),
                        environment.getProperty("aster.persistence.password"), new ObjectMapper())
                : null);
        // Stream deltas are transient; display content is persisted in bounded text blocks.
        runtime.events().excludeFromJournal(io.github.git13166956007.aster.agent.AgentEvents.STREAM_DELTA);
        try {
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.events", AsterServices.EVENTS, runtime.events()));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.policy", AsterServices.POLICY, permissionPolicyEngine(environment)));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.conversations", AsterServices.CONVERSATIONS, conversationStore));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.tools", AsterServices.TOOLS, toolRegistry));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.models", AsterServices.MODELS, modelRegistry));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.chat-model", AsterServices.CHAT_MODEL, chatModel, "core.models"));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.mcp", AsterServices.MCP_SERVERS, mcpServerRegistry, "core.tools"));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.skills", AsterServices.SKILLS, skillRegistry));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.agents", AsterServices.AGENTS, agentProfileRegistry));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.sub-agents", AsterServices.SUB_AGENTS, subAgentProfileRegistry, "core.agents"));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.memories", AsterServices.MEMORIES, memoryManager));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.workspace-memory", AsterServices.WORKSPACE_MEMORY, workspaceMemoryDocument));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.user-memory", AsterServices.USER_MEMORY, userMemoryDocument));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.context", AsterServices.CONTEXT, contextManager, "core.conversations"));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.runs", AsterServices.RUNS, runManager));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.continuations", AsterServices.CONTINUATIONS, continuations));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.workspaces", AsterServices.WORKSPACES, workspaces));
            runtime.install(new io.github.git13166956007.aster.plugin.RuntimeServicePlugin<>(
                    "core.agent-loop", AsterServices.AGENT_LOOP, agentLoop,
                    "core.tools", "core.models", "core.context", "core.runs"));
            agentLoop.setServiceLeaser(runtime::leaseService);
            runtime.loadPlugins(Path.of(environment.getProperty("aster.plugins.directory", "plugins")));
        } catch (Exception exception) {
            throw new IllegalStateException("failed to load ASTER plugins", exception);
        }
        runtime.events().setDeadLetterQueue(new DeadLetterQueue());
        runtime.start();
        return runtime;
    }

    @Bean
    public Scope runtimeScope() {
        return new Scope("runtime");
    }

    @Bean
    public ToolProfileStore toolProfileStore(Environment environment, ObjectMapper objectMapper) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryToolProfileStore();
        return new MariaDbToolProfileStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"), objectMapper);
    }

    @Bean
    public ToolRegistry toolRegistry(ObjectMapper objectMapper, ToolProfileStore profiles,
                                     AuditLogger auditLogger) {
        ToolRegistry registry = new ToolRegistry(profiles, new AuditingToolExecutionListener(auditLogger, objectMapper));
        ObjectNode noArguments = objectMapper.createObjectNode();
        noArguments.put("type", "object");
        registry.register(new ToolDefinition(
                "time_now",
                "Get the current server time in ISO-8601 format.",
                noArguments), arguments -> OffsetDateTime.now().toString());
        return registry;
    }

    @Bean
    public WorkspaceToolProvider workspaceToolProvider(ToolRegistry tools, ObjectMapper objectMapper,
                                                       WorkspaceRegistry workspaces,
                                                       WorkspaceQuotaGuard quota,
                                                       Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.workspace.enabled", "false"));
        WorkspaceToolProvider provider = new WorkspaceToolProvider(workspaces, objectMapper, quota);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean(destroyMethod = "close")
    public WorkspaceProcessToolProvider workspaceProcessToolProvider(ToolRegistry tools, ObjectMapper objectMapper,
                                                                      WorkspaceRegistry workspaces,
                                                                      WorkspaceSandbox sandbox,
                                                                      WorkspaceQuotaGuard quota,
                                                                      Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.process.enabled", "false"));
        WorkspaceProcessToolProvider provider = new WorkspaceProcessToolProvider(
                workspaces, objectMapper, sandbox, quota);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public WorkspaceSandbox workspaceSandbox(Environment environment) {
        String mode = environment.getProperty("aster.tools.process.sandbox.mode", "docker")
                .trim().toLowerCase(java.util.Locale.ROOT);
        boolean enforceAuthentication = Boolean.parseBoolean(environment.getProperty(
                "aster.security.enforce-authentication", "false"));
        boolean requireDockerSandbox = Boolean.parseBoolean(environment.getProperty(
                "aster.security.require-docker-sandbox", "false"));
        if (requireDockerSandbox && !"docker".equals(mode)) {
            throw new IllegalStateException(
                    "aster.security.require-docker-sandbox=true requires Docker sandbox mode");
        }
        if ("docker".equals(mode)) {
            String image = environment.getProperty("aster.tools.process.sandbox.image",
                    "debian@sha256:09afc6087a444deec19abd798c3329eb75ced50e45e37455e4fe638ef4bc84db");
            if (!image.contains("@sha256:") && !image.matches(".*:[0-9][0-9A-Za-z._-]*$")) {
                throw new IllegalStateException("sandbox image must be pinned; use an immutable tag or digest instead of "
                        + image);
            }
            try {
                Process inspect = new ProcessBuilder("docker", "image", "inspect", image)
                        .redirectErrorStream(true).start();
                if (!inspect.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)
                        || inspect.exitValue() != 0) {
                    throw new IllegalStateException("configured workspace sandbox image is unavailable: " + image);
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("sandbox image verification interrupted", exception);
            } catch (java.io.IOException exception) {
                throw new IllegalStateException("workspace sandbox image verification failed", exception);
            }
            return new DockerWorkspaceSandbox(
                image,
                environment.getProperty("aster.tools.process.sandbox.memory", "256m"),
                Double.parseDouble(environment.getProperty("aster.tools.process.sandbox.cpus", "0.5")),
                Boolean.parseBoolean(
                        environment.getProperty("aster.tools.process.sandbox.read-only-workspace", "false")),
                Integer.parseInt(environment.getProperty("aster.tools.process.sandbox.pids-limit", "128")),
                Integer.parseInt(environment.getProperty(
                        "aster.tools.process.sandbox.temp-storage-mb", "64")));
        }
        boolean allowHost = Boolean.parseBoolean(environment.getProperty(
                "aster.tools.process.sandbox.allow-host-execution", "false"));
        if ("host".equals(mode) && allowHost && !enforceAuthentication) return new HostWorkspaceSandbox();
        throw new IllegalStateException("a workspace sandbox is required; use Docker or explicitly enable "
                + "the development-only host sandbox with aster.tools.process.sandbox.allow-host-execution=true "
                + "and disable authenticated deployment");
    }

    @Bean
    public SearchToolProvider searchToolProvider(ToolRegistry tools, ObjectMapper objectMapper,
                                                  WorkspaceRegistry workspaces, Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.search.enabled", "false"));
        SearchToolProvider provider = new SearchToolProvider(workspaces, objectMapper);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public GitToolProvider gitToolProvider(ToolRegistry tools, ObjectMapper objectMapper,
                                            WorkspaceRegistry workspaces, WorkspaceSandbox sandbox,
                                            Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.git.enabled", "false"));
        GitToolProvider provider = new GitToolProvider(workspaces, objectMapper, sandbox);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public HttpFetchToolProvider httpFetchToolProvider(ToolRegistry tools, ObjectMapper objectMapper,
                                                       Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.fetch.enabled", "false"));
        boolean allowPrivate = Boolean.parseBoolean(environment.getProperty("aster.tools.fetch.allow-private-endpoints", "false"));
        HttpFetchToolProvider provider = new HttpFetchToolProvider(objectMapper, allowPrivate);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public PatchToolProvider patchToolProvider(ToolRegistry tools, ObjectMapper objectMapper,
                                                WorkspaceRegistry workspaces, WorkspaceQuotaGuard quota,
                                                Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.patch.enabled", "false"));
        PatchToolProvider provider = new PatchToolProvider(workspaces, objectMapper, quota);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public WebSearchToolProvider webSearchToolProvider(ToolRegistry tools, ObjectMapper mapper,
                                                        Environment environment) {
        String apiUrl = environment.getProperty("aster.tools.search.api-url", "");
        String apiKey = environment.getProperty("aster.tools.search.api-key", "");
        WebSearchToolProvider provider = new WebSearchToolProvider(mapper, apiUrl, apiKey);
        provider.register(tools);
        return provider;
    }

    @Bean
    public TodoStore todoStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryTodoStore();
        return new MariaDbTodoStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public TodoToolProvider todoToolProvider(ToolRegistry tools, ObjectMapper mapper, TodoStore todoStore) {
        TodoToolProvider provider = new TodoToolProvider(mapper, todoStore);
        provider.register(tools);
        return provider;
    }

    @Bean
    public io.github.git13166956007.aster.tool.AskUserToolProvider askUserToolProvider(ToolRegistry tools, ObjectMapper mapper) {
        var provider = new io.github.git13166956007.aster.tool.AskUserToolProvider(mapper);
        provider.register(tools);
        return provider;
    }

    @Bean(destroyMethod = "close")
    public ShellToolProvider shellToolProvider(ToolRegistry tools, ObjectMapper mapper,
                                                WorkspaceRegistry workspaces, WorkspaceSandbox sandbox,
                                                WorkspaceQuotaGuard quota,
                                                Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.shell.enabled", "true"));
        ShellToolProvider provider = new ShellToolProvider(workspaces, mapper, sandbox, quota);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public LspToolProvider lspToolProvider(ToolRegistry tools, ObjectMapper mapper,
                                            WorkspaceRegistry workspaces, WorkspaceSandbox sandbox,
                                            Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.tools.lsp.enabled", "false"));
        LspToolProvider provider = new LspToolProvider(workspaces, mapper, sandbox);
        if (enabled) provider.register(tools);
        return provider;
    }

    @Bean
    public WorkspaceStore workspaceStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryWorkspaceStore();
        return new MariaDbWorkspaceStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public WorkspaceRegistry workspaceRegistry(WorkspaceStore store,
                                               io.github.git13166956007.aster.security.ApiKeyStore identities,
                                               Environment environment) {
        Set<String> commands = Arrays.stream(environment.getProperty("aster.tools.process.allowed-commands", "").split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).collect(java.util.stream.Collectors.toSet());
        return new WorkspaceRegistry(store, environment.getProperty("aster.tools.workspace.directory", "."),
                Long.parseLong(environment.getProperty("aster.tools.workspace.max-read-bytes", "1000000")),
                Long.parseLong(environment.getProperty("aster.tools.workspace.max-write-bytes", "1000000")),
                Boolean.parseBoolean(environment.getProperty("aster.tools.workspace.write-enabled", "false")),
                Integer.parseInt(environment.getProperty("aster.tools.process.max-timeout-seconds", "120")),
                Long.parseLong(environment.getProperty("aster.tools.process.max-output-bytes", "1000000")), commands,
                environment.getProperty("aster.workspace.root",
                        java.nio.file.Path.of(System.getProperty("user.home"), ".aster", "workspaces").toString()),
                identities);
    }

    @Bean
    public ModelProfileStore modelProfileStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryModelProfileStore();
        return new MariaDbModelProfileStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"),
                secretKey(environment), previousSecretKey(environment));
    }

    @Bean
    public ModelHealthStore modelHealthStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryModelHealthStore();
        return new MariaDbModelHealthStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public ModelUsageStore modelUsageStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryModelUsageStore();
        return new MariaDbModelUsageStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public ModelRegistry modelRegistry(ModelProfileStore store, ModelHealthStore healthStore,
                                       ModelUsageStore usageStore, Environment environment) {
        String provider = environment.getProperty("aster.model.provider", "deepseek");
        boolean isXai = "xai".equalsIgnoreCase(provider == null ? "" : provider.trim());
        String baseUrl = environment.getProperty("aster.model.base-url", "");
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = isXai
                    ? environment.getProperty("aster.xai.base-url", "https://api.x.ai/v1")
                    : "https://api.deepseek.com";
        }
        String modelName = environment.getProperty("aster.model.name", "");
        if (modelName == null || modelName.isBlank()) {
            if (isXai) {
                String xaiModel = environment.getProperty("aster.xai.model", "");
                modelName = xaiModel == null || xaiModel.isBlank() ? "grok-4.7" : xaiModel;
            } else {
                modelName = "deepseek-v4-flash";
            }
        }
        String apiKey = environment.getProperty("aster.model.api-key", "");
        if (apiKey == null || apiKey.isBlank()) {
            apiKey = isXai
                    ? environment.getProperty("aster.xai.api-key", environment.getProperty("XAI_API_KEY", ""))
                    : environment.getProperty("DEEPSEEK_API_KEY", "");
        }
        return new ModelRegistry(store, healthStore, usageStore,
                baseUrl,
                provider,
                modelName,
                apiKey,
                environment.getProperty("aster.model.proxy-host", environment.getProperty("DEEPSEEK_PROXY_HOST", "")),
                Integer.parseInt(environment.getProperty("aster.model.proxy-port", environment.getProperty("DEEPSEEK_PROXY_PORT", "0"))));
    }

    @Bean
    public AgentProfileStore agentProfileStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryAgentProfileStore();
        return new MariaDbAgentProfileStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public AgentProfileRegistry agentProfileRegistry(AgentProfileStore store, Environment environment) {
        return new AgentProfileRegistry(store, Integer.parseInt(
                environment.getProperty("aster.agent.max-turns", "8")));
    }

    @Bean
    public AgentContinuationStore agentContinuationStore(Environment environment, RunStore runStore) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryAgentContinuationStore();
        return new MariaDbAgentContinuationStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public SubAgentProfileStore subAgentProfileStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemorySubAgentProfileStore();
        return new MariaDbSubAgentProfileStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public SubAgentProfileRegistry subAgentProfileRegistry(SubAgentProfileStore store, Environment environment) {
        return new SubAgentProfileRegistry(store, Integer.parseInt(
                environment.getProperty("aster.agent.max-turns", "8")));
    }

    @Bean
    public SubAgentSessionStore subAgentSessionStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemorySubAgentSessionStore();
        return new MariaDbSubAgentSessionStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public SubAgentSessionManager subAgentSessionManager(SubAgentSessionStore store, ContextManager contextManager,
                                                         SubAgentRunner subAgentRunner,
                                                         SubAgentProfileRegistry profiles, ModelRegistry models,
                                                         RunManager runs) {
        return new SubAgentSessionManager(store, contextManager, subAgentRunner, profiles, models, runs);
    }

    @Bean(initMethod = "recover")
    public AgentRunRecovery agentRunRecovery(AgentContinuationStore continuations, RunManager runs,
                                             AgentLoop agentLoop,
                                             SubAgentProfileRegistry profiles, SubAgentSessionManager sessions,
                                             SubAgentRunner subAgents) {
        return new AgentRunRecovery(continuations, runs, agentLoop, profiles, sessions, subAgents);
    }

    @Bean
    public MemoryStore memoryStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryMemoryStore();
        return new MariaDbMemoryStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public MemoryManager memoryManager(MemoryStore store, ObjectMapper objectMapper,
                                       WorkspaceMemoryDocument workspaceMemory, WorkspaceRegistry workspaces,
                                       ConversationStore conversations, MemorySyncOutbox outbox,
                                       UserMemoryDocument userMemory) {
        return new MemoryManager(store, objectMapper, workspaceMemory, workspaces, conversations, outbox, userMemory);
    }

    @Bean
    public WorkspaceMemoryDocument workspaceMemoryDocument(WorkspaceRegistry workspaces) {
        return new WorkspaceMemoryDocument(workspaces);
    }

    @Bean
    public MemorySyncOutbox memorySyncOutbox(WorkspaceMemoryDocument documents, MemoryStore store) {
        return new MemorySyncOutbox(documents, store);
    }

    @Bean
    public UserMemoryDocument userMemoryDocument(ObjectMapper objectMapper, ToolRegistry tools,
                                                 Environment environment) {
        UserMemoryDocument document = new UserMemoryDocument(
                java.nio.file.Path.of(environment.getProperty("aster.memory.user-root",
                        java.nio.file.Path.of(System.getProperty("user.home"), ".aster", "users").toString())),
                objectMapper);
        document.registerTools(tools);
        return document;
    }

    @Bean
    public WorkspaceMemoryAudit workspaceMemoryAudit(io.github.git13166956007.aster.security.AuditLogger audit,
                                                     WorkspaceRegistry workspaces) {
        return new WorkspaceMemoryAudit(audit);
    }

    @Bean
    public WorkspaceMemoryToolProvider workspaceMemoryToolProvider(ToolRegistry tools,
                                                                  WorkspaceMemoryDocument memoryDocument,
                                                                  ObjectMapper objectMapper,
                                                                  Environment environment, MemoryManager memoryManager) {
        WorkspaceMemoryToolProvider provider = new WorkspaceMemoryToolProvider(memoryDocument, objectMapper, memoryManager);
        if (Boolean.parseBoolean(environment.getProperty("aster.memory.workspace-tools.enabled", "true"))) {
            provider.register(tools);
        }
        return provider;
    }

    @Bean
    public WorkspaceMemorySearchTool workspaceMemorySearchTool(ToolRegistry tools,
                                                                WorkspaceMemoryDocument memoryDocument,
                                                                ObjectMapper objectMapper, MemoryManager memoryManager) {
        WorkspaceMemorySearchTool provider = new WorkspaceMemorySearchTool(memoryDocument, objectMapper, memoryManager);
        provider.register(tools);
        return provider;
    }

    @Bean
    public ContextSourceToolProvider contextSourceToolProvider(ToolRegistry tools,
                                                              ContextManager contexts,
                                                              ObjectMapper objectMapper) {
        ContextSourceToolProvider provider = new ContextSourceToolProvider(contexts, objectMapper);
        provider.register(tools);
        return provider;
    }

    @Bean
    public RetentionService retentionService(Environment environment) {
        return new RetentionService(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public WorkspaceUsageService workspaceUsageService(WorkspaceRegistry workspaces) {
        return new WorkspaceUsageService(workspaces);
    }

    @Bean
    public WorkspaceQuotaGuard workspaceQuotaGuard(WorkspaceRegistry workspaces,
                                                   WorkspaceUsageService usage,
                                                   Environment environment) {
        System.setProperty("aster.workspace.max-total-bytes", environment.getProperty(
                "aster.workspace.max-total-bytes", "1073741824"));
        return new WorkspaceQuotaGuard(workspaces, usage,
                Long.parseLong(environment.getProperty("aster.workspace.max-total-bytes", "1073741824")));
    }

    @Bean
    public FileRetentionService fileRetentionService() {
        return new FileRetentionService();
    }

    @Bean
    public java.util.concurrent.ScheduledExecutorService retentionScheduler(
            Environment environment, RetentionService retentionService, FileRetentionService fileRetention,
            ConversationStore conversations, WorkspaceMemoryDocument workspaceMemory,
            WorkspaceRegistry workspaces, MemoryManager memoryManager, MemorySyncOutbox outbox) {
        var scheduler = new java.util.concurrent.ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "aster-retention");
            thread.setDaemon(true);
            return thread;
        });
        // Recovery is independent of retention: committed operations must be
        // replayed after restart even when data cleanup is disabled.
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                for (var pending : outbox.pendingWorkspaces()) {
                    var previousPrincipal = io.github.git13166956007.aster.security.SecurityContext.get();
                    String previousTenant = io.github.git13166956007.aster.security.TenantContext.get();
                    try {
                        io.github.git13166956007.aster.security.SecurityContext.set(
                                new io.github.git13166956007.aster.security.Principal(
                                        "system", pending.tenantId(), Set.of("system")));
                        workspaces.requireAccessible(pending.workspaceId());
                        outbox.replay(pending.workspaceId());
                    } catch (Exception exception) {
                        System.getLogger(AsterRuntimeConfiguration.class.getName()).log(
                                System.Logger.Level.WARNING, "Workspace memory recovery failed", exception);
                    } finally {
                        if (previousPrincipal == null) {
                            io.github.git13166956007.aster.security.SecurityContext.clear();
                            io.github.git13166956007.aster.security.TenantContext.set(previousTenant);
                        } else {
                            io.github.git13166956007.aster.security.SecurityContext.set(previousPrincipal);
                        }
                    }
                }
            } catch (Exception exception) {
                System.getLogger(AsterRuntimeConfiguration.class.getName()).log(
                        System.Logger.Level.WARNING, "Workspace memory recovery scan failed", exception);
            }
        }, 0, 60, java.util.concurrent.TimeUnit.SECONDS);
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.retention.enabled", "false"));
        if (enabled) {
            long hours = Long.parseLong(environment.getProperty("aster.retention.conversation-hours", "720"));
            long runHours = Long.parseLong(environment.getProperty("aster.retention.run-hours", "168"));
            long memoryHours = Long.parseLong(environment.getProperty("aster.retention.memory-hours", "4320"));
            double minimumMemoryConfidence = Double.parseDouble(environment.getProperty(
                    "aster.retention.workspace-memory-min-confidence", "0.7"));
            String tenants = environment.getProperty("aster.retention.tenants", "default");
            long fileHours = Long.parseLong(environment.getProperty("aster.retention.file-hours", "168"));
            scheduler.scheduleAtFixedRate(() -> {
                for (String tenant : tenants.split(",")) {
                    if (tenant.isBlank()) continue;
                    try {
                        retentionService.cleanup(tenant.trim(), java.time.Duration.ofHours(hours),
                                java.time.Duration.ofHours(runHours), java.time.Duration.ofHours(memoryHours));
                        var previousPrincipal = io.github.git13166956007.aster.security.SecurityContext.get();
                        io.github.git13166956007.aster.security.SecurityContext.set(
                                new io.github.git13166956007.aster.security.Principal(
                                        "system", tenant.trim(), Set.of("system")));
                        try {
                            for (var workspace : workspaces.list()) {
                                outbox.replay(workspace.id());
                                var expired = workspaceMemory.expiredManagedIds(workspace.id(),
                                        java.time.Duration.ofHours(memoryHours), minimumMemoryConfidence);
                                for (Long memoryId : expired) memoryManager.pruneExpiredWorkspaceMemory(
                                        workspace.id(), memoryId, java.time.Duration.ofHours(memoryHours),
                                        minimumMemoryConfidence);
                            }
                        } finally {
                            if (previousPrincipal == null) {
                                io.github.git13166956007.aster.security.SecurityContext.clear();
                            } else {
                                io.github.git13166956007.aster.security.SecurityContext.set(previousPrincipal);
                            }
                        }
                    } catch (Exception ignored) {
                        // Retention is background maintenance and must not fail request threads.
                    }
                }
            }, 1, Math.max(1, hours), java.util.concurrent.TimeUnit.HOURS);
            scheduler.scheduleAtFixedRate(() -> {
                for (String tenant : tenants.split(",")) {
                    if (tenant.isBlank()) continue;
                    var previousTenant = io.github.git13166956007.aster.security.TenantContext.get();
                    var previousPrincipal = io.github.git13166956007.aster.security.SecurityContext.get();
                    try {
                        io.github.git13166956007.aster.security.SecurityContext.set(
                                new io.github.git13166956007.aster.security.Principal(
                                        "system", tenant.trim(), Set.of("system")));
                        fileRetention.cleanup(
                                workspaces.list().stream().map(profile ->
                                        java.nio.file.Path.of(profile.directory())).toList(),
                                java.nio.file.Path.of(environment.getProperty("aster.uploads.directory", "uploads")),
                                java.time.Duration.ofHours(fileHours), conversations);
                    } catch (Exception ignored) {
                    } finally {
                        if (previousPrincipal == null) io.github.git13166956007.aster.security.SecurityContext.clear();
                        else io.github.git13166956007.aster.security.SecurityContext.set(previousPrincipal);
                    }
                }
            }, 1, Math.max(1, fileHours), java.util.concurrent.TimeUnit.HOURS);
        }
        return scheduler;
    }

    @Bean
    public RunStore runStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryRunStore();
        return new MariaDbRunStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public RunManager runManager(RunStore store) {
        RunManager manager = new RunManager(store);
        try {
            manager.interruptOrphanedChats();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to mark interrupted chat runs", exception);
        }
        return manager;
    }

    @Bean
    public RunSnapshotService runSnapshotService(RunManager runManager) {
        return new RunSnapshotService(runManager);
    }

    @Bean
    public ChatTurnManager chatTurnManager(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new ChatTurnManager(new InMemoryChatTurnStore());
        return new ChatTurnManager(new MariaDbChatTurnStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password")));
    }

    @Bean
    public ChatModel chatModel(ObjectMapper objectMapper, ModelRegistry modelRegistry, Environment environment,
                               io.github.git13166956007.aster.attachment.AttachmentService attachments,
                               io.github.git13166956007.aster.quota.TenantQuotaService tenantQuotaService) {
        ModelRouter router = new ModelRouter(modelRegistry, objectMapper);
        router.setAttachmentService(attachments);
        router.setTenantQuotaService(tenantQuotaService);
        ModelConnectionPool pool = new ModelConnectionPool(
                Integer.parseInt(environment.getProperty("aster.model.pool.max-concurrent", "10")),
                Integer.parseInt(environment.getProperty("aster.model.pool.max-per-minute", "60")));
        router.setConnectionPool(pool);
        modelRegistry.setDefaultTokenizer(new ExactTokenizer());
        return router;
    }

    @Bean
    public io.github.git13166956007.aster.attachment.AttachmentService attachmentService(
            Environment environment, ObjectMapper objectMapper) {
        Path root = Path.of(environment.getProperty("aster.uploads.directory", "uploads"));
        String storageType = environment.getProperty("aster.security.storage.type", "local")
                .trim().toLowerCase(java.util.Locale.ROOT);
        io.github.git13166956007.aster.attachment.BlobStorage storage;
        if ("s3".equals(storageType)) {
            storage = new io.github.git13166956007.aster.attachment.S3CompatibleBlobStorage(
                    environment.getProperty("aster.security.storage.s3-endpoint"),
                    environment.getProperty("aster.security.storage.s3-region", "us-east-1"),
                    environment.getProperty("aster.security.storage.s3-bucket"),
                    environment.getProperty("aster.security.storage.s3-access-key"),
                    environment.getProperty("aster.security.storage.s3-secret-key"));
        } else {
            storage = new io.github.git13166956007.aster.attachment.LocalBlobStorage(root);
        }
        return new io.github.git13166956007.aster.attachment.AttachmentService(root, storage, objectMapper);
    }

    @Bean
    public io.github.git13166956007.aster.attachment.ArtifactToolProvider artifactToolProvider(
            ToolRegistry tools, WorkspaceRegistry workspaces,
            io.github.git13166956007.aster.attachment.AttachmentService attachments, ObjectMapper objectMapper,
            ContextManager contexts) {
        var provider = new io.github.git13166956007.aster.attachment.ArtifactToolProvider(
                workspaces, attachments, objectMapper, contexts);
        provider.register(tools);
        return provider;
    }

    @Bean
    public SkillStateStore skillStateStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemorySkillStateStore();
        return new MariaDbSkillStateStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public SkillRegistry skillRegistry(Environment environment, SkillStateStore stateStore) {
        return new SkillRegistry(environment.getProperty("aster.skills.directory",
                environment.getProperty("ASTER_SKILLS_DIR", "skills")), stateStore);
    }

    @Bean
    public io.github.git13166956007.aster.skill.SkillToolProvider skillToolProvider(
            ToolRegistry tools, SkillRegistry skills, WorkspaceRegistry workspaces, ObjectMapper mapper) {
        var provider = new io.github.git13166956007.aster.skill.SkillToolProvider(skills, workspaces, mapper);
        provider.register(tools);
        return provider;
    }

    @Bean(destroyMethod = "close")
    public AgentLoop agentLoop(Scope runtimeScope, Environment environment, RunMetrics metrics,
                               io.github.git13166956007.aster.security.DlpService dlpService) {
        AgentLoop loop = new AgentLoop(runtimeScope, Integer.parseInt(environment.getProperty("aster.agent.max-turns", "8")));
        loop.setMetrics(metrics);
        loop.setDlpService(dlpService);
        boolean persistent = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (persistent) {
            loop.setSessionApprovalStore(new io.github.git13166956007.aster.security.MariaDbSessionApprovalStore(
                    environment.getProperty("aster.persistence.jdbc-url"),
                    environment.getProperty("aster.persistence.username"),
                    environment.getProperty("aster.persistence.password")));
        }
        return loop;
    }

    @Bean
    public SubAgentRunner subAgentRunner(AgentLoop agentLoop, SubAgentProfileRegistry profiles, RunManager runs) {
        SubAgentRunner runner = new SubAgentRunner(agentLoop, profiles, runs);
        agentLoop.setSubAgentRunner(runner);
        return runner;
    }

    @Bean
    public SubAgentProviderRegistry subAgentProviderRegistry(SubAgentRunner runner) {
        return new SubAgentProviderRegistry(runner);
    }

    @Bean
    public PlanStore planStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryPlanStore();
        return new MariaDbPlanStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public PlanRegistry planRegistry(PlanStore store, WorkspaceRegistry workspaces) {
        return new PlanRegistry(store, workspaces);
    }

    @Bean
    public AdaptivePlanService adaptivePlanService(AgentLoop agentLoop, PlanRegistry planRegistry,
                                                   SubAgentProfileRegistry subAgentProfileRegistry,
                                                   ObjectMapper objectMapper, ToolRegistry toolRegistry,
                                                   SkillRegistry skillRegistry, RunManager runManager,
                                                   ModelRegistry modelRegistry) {
        return new AdaptivePlanService(agentLoop, planRegistry, subAgentProfileRegistry, objectMapper,
                toolRegistry, skillRegistry, runManager, modelRegistry);
    }

    @Bean(initMethod = "recover", destroyMethod = "close")
    public PlanExecutor planExecutor(PlanRegistry planRegistry, AgentLoop agentLoop, SubAgentRunner subAgents,
                                     RunManager runManager) {
        return new PlanExecutor(planRegistry, agentLoop, subAgents, runManager);
    }

    @Bean
    public ConversationStore conversationStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryConversationStore();
        return new MariaDbConversationStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public ContextManager contextManager(ConversationStore conversationStore, WorkspaceRegistry workspaces,
                                         Environment environment) {
        return new ContextManager(conversationStore, Integer.parseInt(
                environment.getProperty("aster.persistence.max-history-messages", "24")), Integer.parseInt(
                environment.getProperty("aster.persistence.max-context-tokens", "12000")), Integer.parseInt(
                environment.getProperty("aster.context.max-provider-tokens", "4000")), workspaces);
    }

    @Bean
    public McpServerStore mcpServerStore(Environment environment, ObjectMapper objectMapper) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryMcpServerStore();
        return new MariaDbMcpServerStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"),
                objectMapper, secretKey(environment), previousSecretKey(environment));
    }

    @Bean
    public McpServerRegistry mcpServerRegistry(McpServerStore store) {
        return new McpServerRegistry(store);
    }

    private static String secretKey(Environment environment) {
        if (Boolean.parseBoolean(environment.getProperty("aster.security.kms.enabled", "false"))) {
            return masterKeyResolver(environment).currentKey().orElse("");
        }
        String configured = environment.getProperty("aster.security.secret-key");
        if (configured != null && !configured.isBlank()) return configured.trim();

        configured = environment.getProperty("ASTER_SECRET_KEY");
        if (configured != null && !configured.isBlank()) return configured.trim();

        String fileName = environment.getProperty("aster.security.secret-key-file", ".aster-secret-key");
        try {
            Path file = Path.of(fileName);
            if (Files.isRegularFile(file)) return Files.readString(file).trim();
        } catch (IOException | RuntimeException ignored) {
            // Keep the existing empty-key behavior so SecretCipher reports the actionable configuration error.
        }
        return "";
    }

    private static String previousSecretKey(Environment environment) {
        if (Boolean.parseBoolean(environment.getProperty("aster.security.kms.enabled", "false"))) {
            return masterKeyResolver(environment).previousKey().orElse("");
        }
        String configured = environment.getProperty("aster.security.previous-secret-key");
        if (configured != null && !configured.isBlank()) return configured.trim();
        configured = environment.getProperty("ASTER_PREVIOUS_SECRET_KEY");
        if (configured != null && !configured.isBlank()) return configured.trim();
        String fileName = environment.getProperty("aster.security.previous-secret-key-file", ".aster-previous-secret-key");
        try {
            Path file = Path.of(fileName);
            if (Files.isRegularFile(file)) return Files.readString(file).trim();
        } catch (IOException | RuntimeException ignored) {
            // Rotation is optional; without the old key, legacy v1 records cannot be decrypted.
        }
        return "";
    }

    private static MasterKeyResolver masterKeyResolver(Environment environment) {
        String provider = environment.getProperty("aster.security.kms.provider", "aws-secrets-manager");
        if (!"aws-secrets-manager".equals(provider)) {
            throw new IllegalArgumentException("unsupported KMS provider: " + provider);
        }
        return new AwsSecretsManagerKeyResolver(
                environment.getProperty("aster.security.kms.current-secret-id"),
                environment.getProperty("aster.security.kms.current-secret-field", "secret"),
                environment.getProperty("aster.security.kms.previous-secret-id"),
                environment.getProperty("aster.security.kms.previous-secret-field", "secret"),
                environment.getProperty("aster.security.kms.region"),
                environment.getProperty("aster.security.kms.endpoint"));
    }

    private static PermissionPolicyEngine permissionPolicyEngine(Environment environment) {
        List<PermissionPolicyEngine.RoleBinding> bindings = new ArrayList<PermissionPolicyEngine.RoleBinding>();
        String configured = environment.getProperty("aster.security.authorization.role-tool-bindings", "");
        for (String entry : configured.split(";")) {
            if (entry.isBlank()) continue;
            String[] parts = entry.split(":");
            if (parts.length != 3) {
                throw new IllegalArgumentException(
                        "role-tool-bindings must use role:tool-name:effect; invalid entry: " + entry);
            }
            bindings.add(new PermissionPolicyEngine.RoleBinding(parts[0].trim(), parts[1].trim(),
                    parts[2].trim()));
        }
        boolean defaultDeny = Boolean.parseBoolean(
                environment.getProperty("aster.security.authorization.tools-default-deny", "false"));
        return new PermissionPolicyEngine(defaultDeny, bindings);
    }

    @Bean
    public McpHealthStore mcpHealthStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryMcpHealthStore();
        return new MariaDbMcpHealthStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public McpResourceSubscriptionStore mcpResourceSubscriptionStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new InMemoryMcpResourceSubscriptionStore();
        return new MariaDbMcpResourceSubscriptionStore(environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"), environment.getProperty("aster.persistence.password"));
    }

    @Bean(destroyMethod = "close")
    public McpClientManager mcpClientManager(McpServerRegistry mcpServerRegistry, ToolRegistry toolRegistry,
                                             ObjectMapper objectMapper, McpHealthStore mcpHealthStore,
                                             McpResourceSubscriptionStore mcpResourceSubscriptionStore,
                                             Environment environment) {
        McpClientManager manager = new McpClientManager(mcpServerRegistry, toolRegistry, objectMapper, mcpHealthStore,
                mcpResourceSubscriptionStore,
                Long.parseLong(environment.getProperty("aster.mcp.reconnect.initial-delay-ms", "1000")),
                Long.parseLong(environment.getProperty("aster.mcp.reconnect.max-delay-ms", "60000")),
                Integer.parseInt(environment.getProperty("aster.mcp.reconnect.max-attempts", "8")),
                Boolean.parseBoolean(environment.getProperty("aster.mcp.security.allow-private-endpoints", "false")));
        manager.restoreEnabled();
        return manager;
    }
    @Bean
    public RunMetrics runMetrics(Environment environment) {
        return new RunMetrics();
    }

    @Bean
    public TeamManager teamManager(Environment environment, ObjectMapper objectMapper) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new TeamManager();
        return new TeamManager(new io.github.git13166956007.aster.team.MariaDbTeamStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"),
                objectMapper));
    }

    @Bean
    public RuntimeServices runtimeServices(AsterRuntime runtime) {
        return new RuntimeServices(runtime);
    }

    @Bean
    public io.github.git13166956007.aster.hook.HookStore hookStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new io.github.git13166956007.aster.hook.InMemoryHookStore();
        return new io.github.git13166956007.aster.hook.MariaDbHookStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public io.github.git13166956007.aster.hook.HookEngine hookEngine(
            io.github.git13166956007.aster.hook.HookStore hookStore,
            AuditLogger auditLogger,
            ToolRegistry toolRegistry,
            AgentLoop agentLoop,
            ContextManager contextManager,
            Environment environment) {
        boolean allowPrivate = Boolean.parseBoolean(
                environment.getProperty("aster.hooks.allow-private-webhooks", "false"));
        io.github.git13166956007.aster.hook.HookEngine engine =
                new io.github.git13166956007.aster.hook.HookEngine(hookStore, auditLogger, allowPrivate);
        toolRegistry.setHookEngine(engine);
        agentLoop.setHookEngine(engine);
        contextManager.setHookEngine(engine);
        return engine;
    }

    @Bean
    public io.github.git13166956007.aster.webhook.WebhookStore webhookStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new io.github.git13166956007.aster.webhook.InMemoryWebhookStore();
        return new io.github.git13166956007.aster.webhook.MariaDbWebhookStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean(destroyMethod = "close")
    public io.github.git13166956007.aster.webhook.WebhookDispatcher webhookDispatcher(
            io.github.git13166956007.aster.webhook.WebhookStore webhookStore,
            Environment environment) {
        boolean allowPrivate = Boolean.parseBoolean(
                environment.getProperty("aster.webhooks.allow-private-endpoints", "false"));
        return new io.github.git13166956007.aster.webhook.WebhookDispatcher(webhookStore, allowPrivate);
    }

    @Bean
    public io.github.git13166956007.aster.schedule.ScheduledJobStore scheduledJobStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new io.github.git13166956007.aster.schedule.InMemoryScheduledJobStore();
        return new io.github.git13166956007.aster.schedule.MariaDbScheduledJobStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean(destroyMethod = "close")
    public io.github.git13166956007.aster.schedule.ScheduledJobService scheduledJobService(
            io.github.git13166956007.aster.schedule.ScheduledJobStore store,
            AgentLoop agentLoop,
            io.github.git13166956007.aster.webhook.WebhookDispatcher webhookDispatcher,
            Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.scheduler.enabled", "true"));
        return new io.github.git13166956007.aster.schedule.ScheduledJobService(
                store, agentLoop, webhookDispatcher, enabled);
    }

    @Bean
    public io.github.git13166956007.aster.checkpoint.CheckpointStore checkpointStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new io.github.git13166956007.aster.checkpoint.InMemoryCheckpointStore();
        return new io.github.git13166956007.aster.checkpoint.MariaDbCheckpointStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public io.github.git13166956007.aster.checkpoint.CheckpointService checkpointService(
            io.github.git13166956007.aster.checkpoint.CheckpointStore checkpointStore,
            ToolRegistry toolRegistry,
            WorkspaceRegistry workspaceRegistry) {
        io.github.git13166956007.aster.checkpoint.CheckpointService service =
                new io.github.git13166956007.aster.checkpoint.CheckpointService(checkpointStore);
        toolRegistry.setCheckpointService(service, workspaceRegistry);
        return service;
    }

    @Bean
    public io.github.git13166956007.aster.model.DualModelRoutingService dualModelRoutingService(
            AgentLoop agentLoop,
            Environment environment) {
        io.github.git13166956007.aster.model.DualModelRoutingConfig defaults =
                new io.github.git13166956007.aster.model.DualModelRoutingConfig(
                        environment.getProperty("aster.model.routing.planning-model-id"),
                        environment.getProperty("aster.model.routing.execution-model-id"),
                        Boolean.parseBoolean(environment.getProperty(
                                "aster.model.routing.escalate-on-failure", "true")));
        io.github.git13166956007.aster.model.DualModelRoutingService service =
                new io.github.git13166956007.aster.model.DualModelRoutingService(defaults);
        agentLoop.setDualModelRouting(service);
        return service;
    }

    @Bean
    public io.github.git13166956007.aster.workspace.WorktreeService worktreeService(
            WorkspaceRegistry workspaceRegistry) {
        return new io.github.git13166956007.aster.workspace.WorktreeService(workspaceRegistry);
    }

    @Bean
    public io.github.git13166956007.aster.quota.TenantQuotaStore tenantQuotaStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new io.github.git13166956007.aster.quota.InMemoryTenantQuotaStore();
        return new io.github.git13166956007.aster.quota.MariaDbTenantQuotaStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public io.github.git13166956007.aster.quota.ScopedQuotaStore scopedQuotaStore(Environment environment) {
        boolean enabled = Boolean.parseBoolean(environment.getProperty("aster.persistence.enabled", "false"));
        if (!enabled) return new io.github.git13166956007.aster.quota.InMemoryScopedQuotaStore();
        return new io.github.git13166956007.aster.quota.MariaDbScopedQuotaStore(
                environment.getProperty("aster.persistence.jdbc-url"),
                environment.getProperty("aster.persistence.username"),
                environment.getProperty("aster.persistence.password"));
    }

    @Bean
    public io.github.git13166956007.aster.quota.TenantQuotaService tenantQuotaService(
            io.github.git13166956007.aster.quota.TenantQuotaStore tenantQuotaStore,
            io.github.git13166956007.aster.quota.ScopedQuotaStore scopedQuotaStore) {
        return new io.github.git13166956007.aster.quota.TenantQuotaService(tenantQuotaStore, scopedQuotaStore);
    }
}
