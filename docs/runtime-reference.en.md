# Runtime Reference

[简体中文](runtime-reference.md) | **English**

This document covers configuration and APIs for models, runtime, persistence, security, and extensions. For quick start, see [README](../README.md).

## Chat and attachments

Select a model, mode, and reasoning effort in the chat input area. Use the add menu to upload attachments and configure tool permissions. Support for reasoning effort levels and vision varies by model. Up to 8 distinct attachments per message; images are capped at 10 MB and text files at 256 KB.

Tool permissions are `REQUEST_APPROVAL`, `RISKY_ONLY`, and `FULL_ACCESS`. Call the streaming chat API directly:

```bash
curl -N -X POST http://localhost:18080/api/v1/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"message":"Call the time_now tool, then tell me the current time."}'
```

### Workspace groups

The left sidebar groups conversations by workspace. Click a workspace row to switch the active workspace, or click its chevron to expand or collapse only that group. The `+` next to a workspace calls `POST /api/v1/conversations` and creates a conversation in that explicit workspace instead of relying on a race-prone global selection. New conversations start with the title `新会话`; the first user message fills in a default title, while an explicit user rename is never overwritten. Legacy conversations without `workspaceId` appear under “未归属” and are not migrated automatically; inaccessible workspaces and their conversations are hidden. A conversation keeps its `workspaceId` for later turns. Switching the active workspace changes the context for new work and tools but does not rewrite existing conversation ownership.

### Message retry and answer versions

The assistant answer action “重新生成回答” starts a retry stream directly; it does not fill the composer, clear a draft, or delete the original answer. A retry builds history from events strictly before the selected user message, keeps that question, and creates an independent branch. Later messages remain in the original conversation, so neither the old answer nor the original conversation is overwritten. The retry uses the currently selected model, Agent, mode, permission, and memory configuration; historical conversations did not save their complete original system prompt, memory, and tool configuration, so the old configuration cannot be reconstructed verbatim.

The retry endpoint is `POST /api/v1/conversations/{id}/messages/{eventId}/retry/stream`; the version list is `GET /api/v1/conversations/{id}/messages/{eventId}/versions`. The `ready` event returns the branch `conversationId`, `questionEventId`, and `runId`, and the client navigates to that branch. `aster_retry_version` links the original question event with all retry branches for the same question; the version list filters branches that are inaccessible or belong to a different workspace. Deleting a conversation removes its version links. A retry request ID must be a UUID; repeating the same request ID recovers the existing run, while reusing it with different parameters returns a conflict. If the target question or earlier history contains an attachment, the request currently returns `400` because branch attachments do not yet have an independent lifecycle. An active Run for the conversation also returns a conflict until it finishes.

## Models and reasoning

### Persistence toggle

Model configuration uses the same persistence toggle. When enabled, model profiles are stored in `aster_model_profile` and survive restarts. The list endpoint returns only `apiKeyConfigured` and never echoes the API key:

```bash
export ASTER_PERSISTENCE_ENABLED=true
```

### Management endpoints

| Endpoint | Method |
| --- | --- |
| Model CRUD | `GET/POST/PATCH/DELETE /api/v1/models` |
| Provider list | `GET /api/v1/models/providers` |
| Activate / test / health / usage | `POST /api/v1/models/{id}/activate`, `/test`, `GET .../health`, `.../usage` |
| Catalog browsing (OpenAI-compatible) | `POST /api/v1/models/catalog`, `POST /api/v1/models/{id}/catalog` |

Catalog requests never persist API keys; the frontend can click catalog entries to backfill the model name. The management API accepts `apiKey: null` to explicitly clear a saved key.

### Profile fields

Profiles persist `provider`, `baseUrl`, `model`, `proxyHost`, `proxyPort`, `enabled`, `active`, `fallbackModelId`, `failoverPolicy`, tool-call/streaming/vision capabilities, `contextWindow`, `temperature`, `topP`, `maxTokens`, frequency penalty, presence penalty, request timeout, extension parameters (`requestOptionsJson`), and per-million-token input/output pricing.

### Extension parameters

Extension parameters must be a JSON object and must not override `model`, `messages`, `stream`, `tools`, `tool_choice`, or separately configured sampling parameters. Use them for provider-specific fields like `reasoning_effort`, `response_format`, and `stop`.

### Fallback and routing

Failover policy supports `any_failure`, `transient_failure`, and `disabled`. Routing persists success count, failure count, recent latency, last success time, and last error. Normal requests retry along the fallback chain; streaming requests switch only before any token is output, to avoid duplicate content. Fallback models must not form a cycle, and a model still referenced as a fallback cannot be deleted.

### Token usage and context

Provider token usage is accumulated in `aster_model_usage`. If a streaming or compatible provider does not return usage, a best-effort estimate is made with the current tokenizer and priced accordingly. Providers may supply a tokenizer; chat context budgets are calculated against the selected model's tokenizer. Chat requests may pass `modelId` to select a model; when absent, the active model is used.

### Plugin extension

Built-in providers: `deepseek`, `openai`, `openai_compatible`. Plugins can obtain the `ModelRegistry` from `AsterServices.MODELS` and register custom `ModelProvider` implementations. Plugins can also register dynamic `ContextProvider` implementations via `AsterServices.CONTEXT`; providers are collected by priority and capped by `ASTER_CONTEXT_MAX_PROVIDER_TOKENS`. Failures do not block chat. `GET /api/v1/context/providers` lists registered providers.

### Chat history and tool-call chain

Chat history preserves assistant `tool_calls`, tool results, and reasoning. Context is restored in OpenAI/DeepSeek message format with the complete tool-call chain.

### Reasoning effort

Chat requests may pass `reasoningEffort` (`none`, `minimal`, `low`, `medium`, `high`, `xhigh`, or `max`) to override the reasoning effort for that run; when omitted, the model configuration is used. The value applies throughout tool calls and approval recovery and does not modify the model profile. Supported values vary by model and must follow provider guidance. For DeepSeek, `none` disables thinking; all other levels enable thinking with `reasoning_effort`.

### Conversation todos

Conversation todos appear as pending, in-progress, or completed in chat. The agent updates them via `todo_add`, `todo_start`, and `todo_done`, and queries them with `todo_list`. `GET /api/v1/conversations/{id}/todos` returns the list for the current conversation. `PATCH /api/v1/conversations/{id}/todos/{todoId}` accepts `status` of `pending`, `in_progress`, or `completed`; the legacy `done` boolean is still accepted.

## Database and keys

### Connection config

The Compose database port can be changed via `ASTER_DB_PORT`. To have the backend listen only on localhost, start with `SERVER_ADDRESS=127.0.0.1 ./gradlew bootRun`.

MariaDB tables are created and checked by each Store's initialisation code. Docker Compose also runs `docker/mariadb/init/001_schema.sql` on first database creation.

Before upgrading to exact identity comparisons, stop all old and new application instances, take a database backup, and verify it can be restored. Do not perform a rolling upgrade. On startup, each Store migrates tenant, user and memory-scope columns to `utf8mb4_nopad_bin`, which distinguishes case, accents and trailing spaces without rewriting identity values. The DDL may lock tables for a prolonged period. Unsupported collations, insufficient privileges, or customized column definitions cause startup to fail and require administrator intervention. DDL is not transactional across tables: if interrupted, keep the service stopped and resolve the error before retrying. Previous case-insensitive comparisons may already have misattributed identities or data; changing collation cannot recover historical ownership, so manually audit affected users, memberships and data before resuming service. The application remains single-instance only; the database migration lock serializes cooperating new migrations but cannot block an old instance from reading or writing.

### Master key

When MariaDB persistence is enabled, keep `ASTER_SECRET_KEY` stable. Model API keys and MCP credentials are stored with AES-GCM wrapping; endpoints never echo raw keys. When launching from IDEA without `ASTER_SECRET_KEY`, the application reads a git-ignored `.aster-secret-key` from the project root. For production, set `ASTER_SECRET_KEY` or `ASTER_SECRET_KEY_FILE` explicitly; the master key is never committed to git.

### Key rotation

To rotate the master key, set `ASTER_SECRET_KEY` to the new key and supply the old key via `ASTER_PREVIOUS_SECRET_KEY`. The application encrypts new writes with the new key and can still read old ciphertext. Existing data is not automatically rewritten; only subsequent updates to a record will use the new key. Remove the old key once no legacy ciphertext remains. Note: early `enc:v1:` ciphertext uses the same master key and remains readable; if the master key changes without the old key being available, those records become undecryptable.

### AWS KMS

In production, the master key can also be sourced from AWS Secrets Manager. Set `ASTER_KMS_ENABLED=true`, `ASTER_KMS_CURRENT_SECRET_ID`, and `ASTER_KMS_REGION`. The application calls `GetSecretValue` at encryption-store initialisation via the standard AWS credential chain and IAM permissions. The secret value may be a raw string or a JSON object with the field specified by `ASTER_KMS_CURRENT_SECRET_FIELD`. For key rotation, point `ASTER_KMS_PREVIOUS_SECRET_ID` at the old secret. No plain-text master-key environment variables are needed when using KMS.

## Authentication and authorization

### OIDC

Standard OIDC Bearer JWT can also be used for authentication. Set `ASTER_OIDC_ENABLED=true`, `ASTER_OIDC_DISCOVERY_URL`, `ASTER_OIDC_ISSUER`, and `ASTER_OIDC_AUDIENCE`. The application fetches JWKS from HTTPS discovery metadata, validates the RS256 signature, issuer, audience, `exp`, and `nbf`, then maps `sub`, the tenant claim, and role claims to the runtime principal. API key authentication and failure rate-limiting remain in effect. When a Bearer value contains two dots, OIDC is attempted first; if missed, API key authentication follows.

### Group-role mapping

If the IdP provides groups rather than runtime roles, configure `ASTER_OIDC_GROUP_ROLES` in the format `group=role1,role2` with semicolons between groups, e.g. `platform-admins=admin;runtime-operators=operator`. Mapped roles are merged with the original role claim and participate directly in `ASTER_AUTHORIZATION_ROLE_TOOL_BINDINGS` tool authorization.

### Host header validation

Inbound HTTP validates the `Host` header first, allowing only `localhost`, `127.0.0.1`, and `[::1]` by default. Requests that match the allow-list proceed to authentication and business handling, reducing DNS rebinding and accidental public-exposure risk. For a production domain, set `ASTER_SECURITY_ALLOWED_HOSTS` to the hostname list without ports. Set it to an empty string to disable validation — recommended only for temporary local debugging.

### Tool role bindings

Tool permissions support runtime role bindings. `ASTER_AUTHORIZATION_ROLE_TOOL_BINDINGS` uses the format `role:tool-name:effect`, with multiple bindings separated by semicolons; effect may be `allow`, `deny`, or `require_approval`. Use `*` as `tool-name` for a wildcard rule for that role. Bindings take precedence over Agent Profile permission mappings; specific tools take precedence over wildcard rules. Set `ASTER_AUTHORIZATION_TOOLS_DEFAULT_DENY` to `true` to deny tool calls for authenticated identities when no rule matches; unauthenticated compatible requests retain the default allow behaviour.

### Failure rate-limiting

When authentication enforcement is on, auth failures are aggregated by client address: by default, 10 consecutive failures within 5 minutes result in a 5‑minute rejection with `429 too-many-attempts` and `Retry-After`. Successful authentication (or anonymous access in non-enforcing mode) resets the counter. `AUTH_FAILED` and `AUTH_RATE_LIMITED` events are written to the audit log.

### Anonymous fallback

Anonymous admin fallback applies only in local development mode with no managed credentials at all. Once `ASTER_ADMIN_API_KEY` is registered or an enabled credential exists in the persistent key store, unauthenticated requests return `401` and anonymous admin is not offered. In production, also set `ASTER_ENFORCE_AUTHENTICATION=true`.

## Agents and sub-agents

### Agent Profile

Agent Profile management: `GET/POST/PATCH/DELETE /api/v1/agents`, and `POST /api/v1/agents/{id}/activate`. Profiles support `mode` (`chat`, `planning`, `execution`), `modelId`, `systemPrompt`, `maxTurns`, `maxToolCalls`, `timeoutSeconds`, `maxDepth`, `enabled`, and `active`; these execution budgets are persisted. Chat requests may pass `agentId` and `mode`; when absent, the active agent profile is used. Planning mode does not expose tools to the model and requires a structured execution plan; Execution mode allows enabled tools.

### Sub-agent Profile

Sub-agent Profile management: `GET/POST/PATCH/DELETE /api/v1/sub-agents`. Each sub-agent can independently configure `mode`, `modelId`, `systemPrompt`, `maxTurns`, a tool allowlist (`allowedToolNames`), a skill allowlist (`skillIds`), `priority`, `costWeight`, `maxConcurrentRuns`, capability tags (`capabilityTags`), and `enabled`. The allowlist is enforced both at model-request time and at tool-execution time. The concurrency limit covers background runs, persistent sessions, and recovering runs. Plan steps can reference `subAgentId`; execution is delegated to that sub-agent. `GET /api/v1/sub-agents/candidates?task=...` returns candidate availability, current load, scores, and match reasons for debugging adaptive dispatch.

### Background execution

Background execution can be started via `POST /api/v1/sub-agents/{id}/runs`; the endpoint responds immediately with a `runId`. Query status with `GET /api/v1/runs/{id}` or subscribe to `GET /api/v1/runs/{id}/events/stream` for history replay and real-time events. Background runs support `POST /api/v1/runs/{id}/cancel` to genuinely interrupt the model thread, and the existing approval endpoint for runs in `WAITING_APPROVAL` state. Run state, events, and async request metadata are persisted in MariaDB. `RUNNING` sub-agent runs are automatically recovered on application restart; recovery does not save or restore the request API key — it reuses the model profile key.

### Persistent sessions

Persistent sub-agent sessions are created with `POST /api/v1/sub-agents/{id}/sessions`; messages are then sent to `POST /api/v1/sub-agents/sessions/{sessionId}/messages`. Session messages reuse the same persistent Conversation, and each message still returns an independent `runId`, so the same Run query, SSE, approval, and cancellation endpoints apply. `GET /api/v1/sub-agents/sessions` lists sessions; `POST /api/v1/sub-agents/sessions/{sessionId}/close` closes a session, after which no further messages are accepted.

### Delegation tool

When an enabled `execution` sub-agent exists, the main agent automatically receives a `delegate_to_subagent` virtual tool. The model submits a `profileId` and an independent `task`. The sub-task reuses the current API key and model routing; results are returned as a tool message. When Run persistence is enabled, the parent-child run tree is recorded, and the maximum depth of both parent and child agents is checked. If tool approval is triggered inside the sub-agent, approval is proxied back to the parent delegation run; approving the parent run continues the sub-task and returns to the main agent.

## Plans

### Standard plans

Plan endpoints: `GET /api/v1/plans`, `GET /api/v1/plans/{id}`, `POST /api/v1/plans`, `POST /api/v1/plans/{id}/approve`, `POST /api/v1/plans/{id}/execute`, and `POST /api/v1/plans/{id}/cancel`. Plans are created with ordered steps, `dependsOn` step numbers, and `maxConcurrency`. Plans requiring human confirmation start in `draft`, move to `approved` after confirmation, and persist each step's `pending/running/completed/failed/cancelled` status during execution. Single-step retry and parallel execution after dependency satisfaction are supported. Completed dependency results are provided as evidence context to subsequent steps. On application restart, plans still `RUNNING` reuse the root Run, cancel stale sub-runs, re-queue interrupted steps, and continue. Steps already waiting for tool approval stay waiting and are not bypassed.

### Adaptive plans

Adaptive planning: `POST /api/v1/plans/adaptive`. It invokes the Planning Agent to produce strict JSON steps. The server enforces a maximum step count, validates structure and dependencies, and performs deterministic matching against sub-agent name, description, tool, and skill capabilities; unmatched steps fall back to the parent agent. Generated results enter the same approval and execution state machine. Also available: `POST /api/v1/plans/adaptive/stream`, which streams `planning_delta`, `planning_reasoning_delta`, `plan_created`, and `done` events. Generated step `maxAttempts` is passed to the executor.

### Dynamic sub-agents

Adaptive plans can pass `allowDynamicSubAgents: true`. When no existing worker matches, the Planning Agent may return a worker description for a step. The server filters out non-existent tools/skills, validates that the model is enabled and supports tool calls, creates and persists an `execution` sub-agent profile with priority, cost weight, concurrency cap, and capability tags, then binds the step to it. Off by default; enable explicitly in the request. Existing workers are evaluated with an interpretable score based on task tokens, tool/skill/capability hits, model match, priority, model input/output pricing, model health/success rate/latency, worker cost, and current load. Workers referencing non-existent or disabled models are marked unavailable with a diagnostic reason.

## Memory

Memory endpoints: `GET /api/v1/memories`, `GET /api/v1/memories/search`, `POST /api/v1/memories`, and `DELETE /api/v1/memories/{id}`. Memories are isolated by `namespace + subjectKey`. The current chat auto-retrieves relevant memories with `conversation + conversationId` and injects them into system context. The Memories page in frontend settings supports adding and deleting memories. Set `ASTER_MEMORY_AUTO_EXTRACT_ENABLED=true` to automatically extract a small number of persistent facts/preferences after each chat completion. Suspected keys, passwords, and short-lived task information are filtered out; duplicates are avoided. Extraction failure does not affect chat results.

Workspace memory lives in the workspace root `MEMORY.md`; user memory is separately scoped by tenant and user under `ASTER_USER_MEMORY_ROOT` (default `~/.aster/users`). When MariaDB is enabled, `aster_memory` stores memory records, provenance, and scope metadata, while `.MEMORY.index.jsonl` and `.MEMORY.outbox.json` in the workspace directory hold the index and pending synchronisation operations. The readable Markdown body remains the main long-term knowledge representation. Workspace and user memory are read and written through `GET/PUT /api/v1/workspaces/{id}/memory`, `.../memory/characters`, `.../memory/range` and `GET/PUT /api/v1/users/me/memory`, `.../memory/characters`, `.../memory/range`; workspaces also expose `POST /api/v1/workspaces/{id}/memory/reindex` to rebuild the index.

Memory is not injected into the model context in full by default. The agent can use `memory_outline`, `memory_read`, and `memory_search` to locate workspace `MEMORY.md` by heading, character page, or keyword, and `user_memory_read` and `user_memory_search` for user preferences; `skill_read_resource` reads enabled Skill resources in byte pages. The frontend edits bounded character pages with document-version checks. Character pagination streams the file and retains only the requested page, but still scans the entire file (up to 2 MB) for the version hash and total length. Edits still read the whole file. Built-in stores scan event pages for source search, retrieval and model windows, but each oversized event is decoded in full; ordinary conversation search can still load the complete history. Plugin stores must provide a stable conversation generation; default pagination may still load the full stream. Managed workspace edits and recovery share a MariaDB lock, but external editors and sandbox commands do not participate and can conflict. The application as a whole remains single-instance only.

Memory pages containing CRLF are read-only in the frontend to prevent browser textareas from changing line endings; edit those pages externally if needed. Non-UTF-8 memory files are rejected rather than decoded with replacement characters.

Memory reads open the final path without following symbolic links and with nonblocking mode, then verify that the opened descriptor is a regular file. Safe reading currently supports macOS and 64-bit Linux x86-64/ARM64; other platforms fail closed instead of using an unsafe open. Concurrent external in-place writes can still produce an inconsistent streaming snapshot.

After MariaDB retention removes expired conversation content and events, it retains a conversation-ID tombstone without the title or summary so old requests cannot target a new workspace using the same ID. Tombstones consume a small amount of persistent database space; conversation IDs are not automatically reused.

## Run tracking and recovery

### Endpoints

| Endpoint | Method |
| --- | --- |
| Run list / details | `GET /api/v1/runs`, `GET /api/v1/runs/{id}` |
| Snapshot / events / stream | `GET /api/v1/runs/{id}/snapshot`, `.../events`, `.../events/stream` |
| Run tree / cancel | `GET /api/v1/runs/{id}/tree`, `POST /api/v1/runs/{id}/cancel` |

### Data persistence

When MariaDB is enabled, `aster_run_display_item` stores ordered display steps, and streaming text is stored in UTF-8 content blocks of at most 16 KiB in `aster_run_content_block`. Standalone tasks write changes roughly once per second, and immediately on step completion and terminal states. SSE deltas are kept only in a bounded in-process buffer. On reconnection, the client first receives the current run state, then subsequent deltas. The client refetches state when the buffer expires. Display records are not used as model context or agent execution continuations. The legacy `aster_run_stream_chunk` is retired; no old data is migrated. `aster_event_journal` still stores other run events but no longer stores per-token model text deltas.

### Recovery boundaries

The current recovery flow supports a single application instance: on startup, residual `RUNNING` chats are marked as interrupted, with committed content preserved. Running multiple application instances against a shared database is not supported. Network reconnection recovers the latest content and ongoing deltas from memory. After a process crash, only the last successfully saved content is recoverable — approximately one second may be lost under normal conditions, more under database write anomalies, and generation cannot resume from the original token. Power-loss guarantees depend on database and storage sync/flush configuration and require environment-specific power-failure testing.

`aster_chat_turn` records the request ID. User messages in a new conversation can be associated with a run via a stable ID. Turns, user messages, and Runs are not yet in a single transaction, so they should not be described as a complete exactly-once guarantee.

## Conversations and tools

### Conversation management

The same `conversationId` reuses recent message history; when absent, the service creates a new conversation ID. Conversation management endpoints:

| Operation | Endpoint |
| --- | --- |
| Create a conversation in a workspace | `POST /api/v1/conversations` with `{"workspaceId":"..."}` |
| List / rename / delete | `GET/PATCH/DELETE /api/v1/conversations/{id}` |
| Search | `GET /api/v1/conversations/search?query=...` |
| Tool management | `GET /api/v1/tools`, `PATCH /api/v1/tools/{name}` |

Deleting a conversation writes a deletion event so the conversation and its messages are no longer displayed; conversation events are not immediately physically removed. Tool management body example: `{"enabled":false}`. Each conversation returned by `GET /api/v1/conversations` includes `workspaceId`; the sidebar groups by that field and shows legacy unassigned conversations separately without moving them into the active workspace.

### Custom tools and MCP recovery

Custom debug tools persist name, description, JSON Schema, fixed return value, and enabled state when MariaDB is enabled, and are restored on restart. Built-in tools and connected MCP tools remain registered by the runtime. MCP Server configuration is also persisted; enabled servers attempt reconnection asynchronously after startup without blocking application launch. Explicitly call `POST /api/v1/mcp/servers/{id}/connect` to retry.

## Workspace and command execution

### File tools

Workspace file tools are controlled real-execution adapters, off by default. When enabled, `workspace_list_files`, `workspace_read_file`, and `workspace_write_file` are registered. Whether write tools are actually usable depends on the current Workspace Profile's write toggle and the caller's workspace role. A Workspace Profile stores name, directory, enabled/active state, read/write byte limits, process timeout/output caps, and a command allowlist. When MariaDB is enabled, profiles are saved to `aster_workspace_profile`. Workspaces belong to a tenant; users join them through `aster_workspace_member`, and one user may belong to multiple workspaces. `ASTER_WORKSPACE_ROOT` assigns server-controlled directories; ordinary users cannot point a workspace at an arbitrary host path. All paths must be within the current profile directory; symlinks and absolute paths are rejected. Each write-tool invocation goes through the existing tool-approval flow:

```bash
export ASTER_WORKSPACE_TOOLS_ENABLED=true
export ASTER_WORKSPACE_DIR=/path/to/sandbox
export ASTER_WORKSPACE_WRITE_ENABLED=true
export ASTER_WORKSPACE_MAX_READ_BYTES=1000000
export ASTER_WORKSPACE_MAX_WRITE_BYTES=1000000
```

### Command execution

To let the agent execute local commands, additionally enable the controlled `workspace_exec` tool. It only runs program names in the current Workspace Profile's command allowlist; arguments are passed directly to the chosen sandbox without shell interpolation. Invocations require human approval by default and are subject to the profile's timeout and output limits. Production defaults to Docker sandboxing with networking disabled, privilege escalation blocked, all capabilities dropped, and limits on memory, CPU, process count, and temporary storage:

```bash
export ASTER_WORKSPACE_PROCESS_ENABLED=true
export ASTER_WORKSPACE_PROCESS_COMMANDS=git,printf
export ASTER_WORKSPACE_PROCESS_MAX_TIMEOUT_SECONDS=120
export ASTER_WORKSPACE_PROCESS_MAX_OUTPUT_BYTES=1000000
export ASTER_WORKSPACE_PROCESS_SANDBOX_MODE=docker
export ASTER_WORKSPACE_PROCESS_SANDBOX_IMAGE=debian@sha256:09afc6087a444deec19abd798c3329eb75ced50e45e37455e4fe638ef4bc84db
export ASTER_WORKSPACE_PROCESS_SANDBOX_MEMORY=256m
export ASTER_WORKSPACE_PROCESS_SANDBOX_CPUS=0.5
export ASTER_WORKSPACE_PROCESS_SANDBOX_READ_ONLY_WORKSPACE=true
```

The sandbox workspace allows process writes by default. Set `ASTER_WORKSPACE_PROCESS_SANDBOX_READ_ONLY_WORKSPACE` to `true` to mount `/workspace` read-only inside Docker — suitable for read-only analysis commands. Keep it `false` (default) when writes are needed.

`ASTER_WORKSPACE_MAX_TOTAL_BYTES` checks projected managed writes and periodically monitors workspace use while commands run. It is not a filesystem-enforced hard quota: concurrent, high-speed writes can exceed the threshold between checks. Deployments requiring a strict disk limit need storage-level hard quotas and monitoring.

The workspace root and all its parent directories must be managed by a trusted host administrator and must not be replaceable by tenants or sandbox processes. Path isolation does not protect against an untrusted host process replacing those directories.

File tools do not provide transactions against external writers: patch checks the source before replacement, but an external process can still race the check and replacement. Replacement does not preserve all ACLs, extended attributes, or hard-link relationships. Creating a new patch target or writing a regular file may leave an incomplete file on write failure. Use version control or backups for important data and avoid concurrent editing.

### Shell execution

`shell_exec` is enabled by default for pipes, redirection, and full `sh -c` syntax. Like `workspace_exec`, Git, and LSP, it must use the same `WorkspaceSandbox` and runs in Docker by default. The working directory must be within the current Workspace Profile and both the workspace and current user must be writable. Every invocation requires approval (except when `FULL_ACCESS` explicitly permits it) and is subject to the workspace timeout and output caps. If Docker or the sandbox is unavailable, execution fails closed rather than falling back to the host. Host execution is available only with explicit development-only settings and when authentication is disabled.

Sandbox mounts exclude host submounts inside the workspace, and fail closed if Docker cannot enforce this. Git and LSP inspections always mount the workspace read-only, regardless of its normal write settings, and are unavailable in development host mode. Java diagnostics disable annotation processors; Java and Python compilation output goes to temporary storage. The default sandbox image does not include Git or language toolchains: configure a trusted image containing the desired tools to use those features.

### Host processes and JVM diagnostics

The Docker sandbox uses an isolated process namespace and disables network and IPC by default; the workspace is exposed only as a bind mount. Commands such as `ps`, `jps`, `jcmd`, `jstack`, or `jstat` inside the sandbox therefore see sandbox processes and cannot directly enumerate or attach to Java processes on the host. With Docker Desktop on macOS, the container also runs inside a Linux VM, separated from macOS host processes; the default image may not include JDK diagnostic tools. The current runtime has no dedicated host-JVM diagnostic tool, so `shell_exec` should not be treated as a way to inspect host JVM processes.

Opening a general host shell would undermine the isolation boundary. A controlled host-diagnostic channel should instead be separately authorized, with an allowlist of processes and fixed read-only operations, approval, timeout, output limits, and audit logging. Thread stacks and heap data can contain sensitive information, and heap dumps or class histograms can affect the target process. Routine file, build, and test commands remain in the sandbox. Host development mode is only for explicitly configured development environments and is not the default.

### Management endpoints

Workspace management: `GET/POST /api/v1/workspaces`, `PATCH/DELETE /api/v1/workspaces/{id}`, `POST /api/v1/workspaces/{id}/activate`, and membership endpoints `GET/POST /api/v1/workspaces/{id}/members` and `DELETE /api/v1/workspaces/{id}/members/{userId}`. Workspace tools cannot be executed via HTTP by bypassing agent approval. Plugins and MCP tools continue to share the unified `ToolRegistry`, allowlist, approval, and Run Trace boundaries.

## Context management

### Window and trimming

The context window is bounded by both `ASTER_MAX_HISTORY_MESSAGES` and `ASTER_MAX_CONTEXT_TOKENS`, trimming oldest-first. Long conversations generate bounded handoff summaries before each chat turn. Summaries are stored independently on the conversation record and injected temporarily when reading context; original messages are never rewritten. After compaction, `context_search` and `context_read` can reopen original messages by index and bounded window.

Summaries are lossy and cannot preserve every detail. Source retrieval requires the original messages to remain within their retention period. If a model has no configured context window or exact tokenizer, the request budget is an estimate with headroom rather than an absolute token guarantee.

For subsequent `context_read` pages, pass the first page's `eventId` as `expectedEventId` to detect a message-index change. The captured sequence boundary excludes later appends but is not a database transaction snapshot; the scan fails and asks for a retry if it detects cleanup gaps.

### Conversation operation endpoints

| Operation | Endpoint |
| --- | --- |
| Manual compaction | `POST /api/v1/conversations/{id}/compact` |
| View context state | `GET /api/v1/conversations/{id}/context` |
| Message replay | `GET /api/v1/conversations/{id}/messages` |
| Message search | `GET /api/v1/conversations/{id}/search?query=...` |
| Fork conversation | `POST /api/v1/conversations/{id}/fork` |

`GET /api/v1/conversations/{id}/context` shows current message count, estimated token count, and whether trimming occurred. When the summary model is unavailable, the system falls back to the original trimming strategy. A compatible estimate is used by default; providers can supply a more precise implementation via `ModelTokenizer`. Forking copies messages and summaries and inherits the source workspace ID.

### Debug tools

Debug tools can be added on the Tools page in settings. With MariaDB persistence enabled, custom tool name, description, JSON Schema, fixed return value, enabled state, and approval policy are saved and restored on restart. Real business-execution tools are integrated through plugins or MCP.

## MCP

MCP Server management uses the official Java SDK `0.17.0` and supports `stdio`, `sse`, and `streamable_http`. For HTTP endpoints, supply the service address; sensitive parameters should use Credential References or encrypted Headers/Environment — do not put keys in URLs. After configuration, call `POST /api/v1/mcp/servers/{id}/connect` to establish a session. Tools are automatically synchronised into the unified ToolRegistry. `refresh` and `disconnect` refresh tool listings and release the connection, respectively. MCP also exposes resource listing/reading, prompt listing/loading, and `GET /api/v1/mcp/servers/{id}/health`. The frontend MCP panel supports direct debugging. Resource subscriptions are saved to `aster_mcp_resource_subscription` and re-subscribed on reconnection after restart. Deleting a server cascades to clean up subscriptions. MCP tools are exposed as `mcp_<server-id>_<tool-name>`, using only model-compatible alphanumeric characters, underscores, and hyphens to avoid name collisions across servers. Server-level approval policies are persisted and applied to synchronised tools.

## Plugins

Plugins are loaded from `plugins/` by default; override with `ASTER_PLUGINS_DIR`. Plugins register via `META-INF/services/io.github.git13166956007.aster.plugin.AsterPlugin`.

## Skills

Skills use a filesystem directory, defaulting to `skills/` in the project root; override with `ASTER_SKILLS_DIR`. Each skill's entry point is `skills/<name>/SKILL.md` and supports simple front matter. `version` defaults to `0.1.0`. Ordinary files next to the entry file are indexed as relative resources:

```markdown
---
name: Writing Style
description: Keep answers concise and structured.
version: 1.0.0
enabled: true
---

Place concrete agent instructions here. When enabled, this is appended to every agent-run system prompt.
```

Skill management: `GET /api/v1/skills`, `PATCH /api/v1/skills/{id}`, and `POST /api/v1/skills/refresh`. The frontend `MCP` and `Skills` pages can also manage them. External ZIP packages can be previewed with `POST /api/v1/skills/import/preview` and imported with `POST /api/v1/skills/import?id=<id>` (workspace imports also pass `workspaceId`). Workspace Skills can also be created directly with `POST /api/v1/skills/workspace?workspaceId=<id>`, and `POST /api/v1/skills/draft` generates an editable draft.

The frontend `Skills` page additionally supports installing or updating controlled `skills/<id>/SKILL.md` via `POST /api/v1/skills`, and uninstalling a skill package via `DELETE /api/v1/skills/{id}`. IDs allow only safe directory names; body size is capped at 1 MB. Uninstalling also cleans up the persisted enabled state.

The Skills page supports ZIP preview and import with bounded paths, entry counts and expanded size. Imported skills are disabled until reviewed and enabled; scripts never execute merely because an archive was installed or read. Resources can be read in bounded byte pages via the UI or `skill_read_resource`, up to 2 MB per file. Tenant skills require tenant administrators to manage; workspace skills are managed by workspace owners or administrators and visible only to authorized workspace members. Workspace skill IDs use the `workspace:` prefix and execution uses the workspace pinned to the run. The built-in `create_skill` guidance is read-only; the page can generate a model-assisted draft, but only an explicit save writes it.

Use `/compact` in chat to request manual compaction without waiting for the automatic threshold. It invokes a model and retains source events, subject to configured retention. The server rejects already-active runs, but currently does not provide a global atomic lock preventing a new run from starting concurrently with compaction.

With MariaDB persistence enabled, skill enabled/disabled state is saved to `aster_skill_state`. Skill body text and resources are still read from `ASTER_SKILLS_DIR`. Application restart does not automatically execute remote or local skills; only configuration state is restored.

The current default model is `deepseek-v4-flash`, with a built-in `time_now` tool. The model client is an OpenAI-compatible DeepSeek Chat Completions adapter. MCP tools and local tools both enter the Agent Loop through the same `ToolRegistry` boundary.

For detailed capability gaps and implementation sequencing, see [`docs/runtime-roadmap.md`](runtime-roadmap.md).

If IDEA does not auto-detect the JDK, set the project SDK and Gradle JVM to Java 17 or later.
