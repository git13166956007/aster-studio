# 运行时参考

**简体中文** | [English](runtime-reference.en.md)

本文整理模型、运行、持久化、安全及扩展能力的配置和接口。快速启动请参阅 [README](../README.md)。

## 对话与附件

在聊天输入区选择模型、工作模式和推理强度，通过添加菜单上传附件、设置工具权限。不同模型支持的推理强度和视觉能力不同。每条消息最多上传 8 个不同附件，单张图片上限 10 MB，文本文件上限 256 KB。

工具权限可选 `REQUEST_APPROVAL`、`RISKY_ONLY` 和 `FULL_ACCESS`。可以直接调用流式对话接口：

```bash
curl -N -X POST http://localhost:18080/api/v1/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"message":"请调用 time_now 工具，然后告诉我当前时间。"}'
```

### 工作空间分组

前端左侧栏按工作空间分组显示会话。点击工作空间行切换当前工作空间，点击箭头单独展开或折叠分组；工作空间旁的 `+` 调用 `POST /api/v1/conversations`，在指定工作空间创建新会话，不依赖全局“当前工作空间”的竞态选择。新会话初始标题为“新会话”，首条用户消息会补全默认标题；用户显式重命名后不会被覆盖。旧会话没有 `workspaceId` 时显示在“未归属”分组，不会自动迁移；当前用户无权访问的工作空间及其会话不会显示。会话创建后保留其 `workspaceId`，后续对话继续沿用该绑定；切换当前工作空间只改变后续新建会话和工具上下文，不会改写已有会话归属。

### 消息重试与回答版本

聊天消息的回答操作提供“重新生成回答”，点击后直接启动重试流，不会清空输入框草稿，也不会删除原回答。重试以目标用户消息之前的事件构建历史，保留目标用户消息并创建独立分支；后续消息只留在原会话，因此旧回答和原会话上下文都不会被覆盖。重试使用当前选择的模型、Agent、模式、权限和记忆配置；历史会话没有保存当时的完整系统提示、记忆和工具配置时，不能逐字还原旧配置。

重试接口为 `POST /api/v1/conversations/{id}/messages/{eventId}/retry/stream`，版本列表为 `GET /api/v1/conversations/{id}/messages/{eventId}/versions`。`ready` 事件会返回分支 `conversationId`、`questionEventId` 和 `runId`；客户端据此前切到分支。`aster_retry_version` 将原始问题事件与同一问题的所有重试分支关联，版本列表会过滤无权访问或工作空间不一致的分支。删除会话时会清理其版本关联。重试请求 ID 必须是 UUID；重复提交相同请求 ID 会恢复已有运行，不同参数复用同一请求 ID 会返回冲突。目标问题或更早历史包含附件时当前会返回 `400`，因为分支附件尚未拥有独立的生命周期。已有活跃 Run 时会返回冲突，需等待其结束。

## 模型与推理

### 持久化开关

模型配置也使用同一个持久化开关。启用后，模型 Profile 会保存到 `aster_model_profile`，应用重启后仍然可用；列表接口只返回 `apiKeyConfigured`，不会回显 API Key：

```bash
export ASTER_PERSISTENCE_ENABLED=true
```

### 管理接口

| 接口 | 方法 |
| --- | --- |
| 模型 CRUD | `GET/POST/PATCH/DELETE /api/v1/models` |
| Provider 列表 | `GET /api/v1/models/providers` |
| 激活 / 测试 / 健康 / 用量 | `POST /api/v1/models/{id}/activate`, `/test`, `GET .../health`, `.../usage` |
| 目录浏览（兼容 OpenAI） | `POST /api/v1/models/catalog`, `POST /api/v1/models/{id}/catalog` |

目录请求不会持久化 API Key，前端可点击目录项回填模型名。管理 API 的 `apiKey: null` 可以显式清除已保存的 Key。

### Profile 持久化字段

Profile 持久化 `provider`、`baseUrl`、`model`、`proxyHost`、`proxyPort`、`enabled`、`active`、`fallbackModelId`、`failoverPolicy`、工具调用/流式/Vision 能力、`contextWindow`、`temperature`、`topP`、`maxTokens`、频率惩罚、存在惩罚、请求超时、扩展参数 `requestOptionsJson`，以及每百万 Token 的输入/输出价格。

### 扩展参数

扩展参数必须是 JSON 对象，不能覆盖 `model`、`messages`、`stream`、`tools`、`tool_choice` 或已单独配置的采样参数。可用于配置 `reasoning_effort`、`response_format`、`stop` 等 Provider-specific 字段。

### Fallback 与路由

Fallback 策略支持 `any_failure`、`transient_failure` 和 `disabled`。路由会持久化成功次数、失败次数、最近延迟、最近成功时间和最近错误。普通请求沿备用模型链重试；流式请求只在尚未输出任何 token 时切换，避免重复内容。备用模型不能形成环，也不能删除仍被引用的模型。

### Token 用量与上下文

Provider 返回的 Token usage 累计到 `aster_model_usage`；流式或兼容 Provider 未返回 usage 时用当前 tokenizer 估算并按配置价格计费。Provider 可提供 tokenizer，聊天上下文按所选模型的 tokenizer 计算预算。聊天请求可传 `modelId` 选择模型，不传时使用当前 active 模型。

### 插件扩展

内置 Provider：`deepseek`、`openai`、`openai_compatible`。插件可从 `AsterServices.MODELS` 取得 `ModelRegistry` 注册自定义 `ModelProvider`，也可通过 `AsterServices.CONTEXT` 注册动态 `ContextProvider`，按优先级收集并受 `ASTER_CONTEXT_MAX_PROVIDER_TOKENS` 限制，失败不阻断聊天。`GET /api/v1/context/providers` 可查看已注册 Provider。

### 聊天历史与工具调用链

聊天历史还会保存 assistant 的 `tool_calls`、工具结果和 reasoning，恢复上下文时会按 OpenAI/DeepSeek 消息格式重新发送完整工具调用链。

### 推理强度

聊天请求可选传 `reasoningEffort`（`none`、`minimal`、`low`、`medium`、`high`、`xhigh` 或 `max`）覆盖本次运行的模型推理强度；省略时沿用模型配置。所选值会贯穿工具调用及审批恢复，不修改模型 Profile。不同模型支持的值不同，须按供应商要求选择；DeepSeek 的 `none` 会关闭 thinking，其余档位会启用 thinking 并传入 `reasoning_effort`。

### 会话待办

聊天中的会话待办会按待办、进行中和已完成显示；Agent 可通过 `todo_add`、`todo_start`、`todo_done` 更新状态，并通过 `todo_list` 查询。`GET /api/v1/conversations/{id}/todos` 返回当前会话的列表，`PATCH /api/v1/conversations/{id}/todos/{todoId}` 可用 `status` 设置 `pending`、`in_progress` 或 `completed`；旧的 `done` 布尔参数仍可使用。

## 数据库与密钥

### 连接配置

Compose 的数据库端口可通过 `ASTER_DB_PORT` 修改。需要后端只监听本机时，可以用 `SERVER_ADDRESS=127.0.0.1 ./gradlew bootRun` 启动。

MariaDB 表由各 Store 的初始化代码创建和检查；Docker Compose 首次创建数据库时也会执行 `docker/mariadb/init/001_schema.sql`。

升级到使用精确身份比较的版本前，必须停止所有新旧应用实例并备份数据库，确认备份可恢复后再启动升级；不要滚动升级。启动时各 Store 会将租户、用户及记忆作用域相关列迁移为 `utf8mb4_nopad_bin`，区分大小写、重音和尾随空格，且不改写身份值。迁移使用 DDL，可能长时间锁表；不支持该排序规则、权限不足或列定义被定制时会拒绝启动，需由管理员人工处理。DDL 并非跨表事务，迁移中断后应保持服务停机，排查后重试。旧版可能已按不精确规则错误关联身份和数据，变更排序规则无法恢复历史归属；上线前必须人工核对相关用户、成员关系和数据。应用整体仍仅支持单实例部署，数据库迁移锁只用于串行化新版迁移，不能阻止旧版读写。

### 主密钥

启用 MariaDB 时需要保持 `ASTER_SECRET_KEY` 不变。模型 API Key 和 MCP 凭证会使用 AES-GCM 封装后保存，接口不会回显原始密钥。IDEA 本地启动时，如果没有设置 `ASTER_SECRET_KEY`，应用会读取项目根目录下被 Git 忽略的 `.aster-secret-key`；生产环境建议显式设置 `ASTER_SECRET_KEY` 或 `ASTER_SECRET_KEY_FILE`，主密钥不会写入 Git。

### 密钥轮换

轮换主密钥时，将 `ASTER_SECRET_KEY` 设置为新密钥，同时通过 `ASTER_PREVIOUS_SECRET_KEY` 提供旧密钥；应用会用新密钥加密后续写入，并能继续读取旧密文。已保存的数据不会自动重写，只有下一次更新对应记录时才会改用新密钥。确认没有遗留旧密文后，可以移除旧密钥。注意：早期 `enc:v1:` 密文仍使用同一主密钥可读；一旦主密钥变更且没有提供旧密钥，这些记录将无法解密。

### AWS KMS

生产环境也可以把主密钥托管到 AWS Secrets Manager。设置 `ASTER_KMS_ENABLED=true`、`ASTER_KMS_CURRENT_SECRET_ID` 和 `ASTER_KMS_REGION` 后，应用会在初始化加密存储时通过 AWS 标准 credential chain 和 IAM 权限调用 `GetSecretValue`。Secret 值可以是原始字符串，也可以是 JSON 对象并用 `ASTER_KMS_CURRENT_SECRET_FIELD` 指定字段；密钥轮换时把旧 Secret 配到 `ASTER_KMS_PREVIOUS_SECRET_ID`。使用 KMS 时不需要再设置普通主密钥环境变量。

## 认证与授权

### OIDC

标准 OIDC Bearer JWT 也可用于认证。设置 `ASTER_OIDC_ENABLED=true`、`ASTER_OIDC_DISCOVERY_URL`、`ASTER_OIDC_ISSUER` 和 `ASTER_OIDC_AUDIENCE` 后，应用会从 HTTPS discovery 元数据获取 JWKS，校验 RS256 签名、issuer、audience、`exp` 和 `nbf`，再把 `sub`、租户 claim 和角色 claim 映射到运行时 Principal；API Key 认证和失败限速保持不变。Bearer 值包含两个点号时优先尝试 OIDC，未命中后仍会进入 API Key 认证。

### 组角色映射

如果 IdP 提供的是用户组而不是运行时角色，可通过 `ASTER_OIDC_GROUP_ROLES` 配置映射，格式为 `group=role1,role2`，多组用分号分隔，例如 `platform-admins=admin;runtime-operators=operator`。映射后的角色会与原始 role claim 合并，并直接参与 `ASTER_AUTHORIZATION_ROLE_TOOL_BINDINGS` 工具授权。

### Host 头校验

入站 HTTP 会先校验 `Host` 头，默认只允许 `localhost`、`127.0.0.1` 和 `[::1]`，命中允许列表后才进入认证和业务处理，可减少 DNS rebinding 和公网误暴露风险。部署在正式域名时，通过 `ASTER_SECURITY_ALLOWED_HOSTS` 设置主机名列表，端口不需要写入；将该值设为空字符串可关闭校验，仅建议用于临时本地调试。

### 工具角色绑定

工具权限支持运行时角色绑定。`ASTER_AUTHORIZATION_ROLE_TOOL_BINDINGS` 使用 `role:tool-name:effect` 格式，多个绑定用分号分隔，effect 可以是 `allow`、`deny`、`require_approval`；`tool-name` 可写 `*` 表示该角色的通配规则。绑定优先于 Agent Profile 的权限映射，具体工具优先于通配规则。把 `ASTER_AUTHORIZATION_TOOLS_DEFAULT_DENY` 设为 `true` 后，已认证身份在没有任何规则命中时默认拒绝工具调用；未认证的兼容请求保持原有默认允许行为。

### 失败限速

启用认证强制时，认证失败会按客户端地址聚合：默认 5 分钟内连续失败 10 次后拒绝 5 分钟，返回 `429 too-many-attempts` 和 `Retry-After`。成功认证或非强制模式下的匿名访问会重置该地址计数，`AUTH_FAILED` 和 `AUTH_RATE_LIMITED` 会进入审计事件。

### 匿名兜底

匿名管理员兜底只适用于完全没有受管凭据的本地开发模式。一旦 `ASTER_ADMIN_API_KEY` 注册成功，或持久化 Key Store 中已有启用凭据，未认证请求都会返回 `401`，不会退回匿名管理员；生产环境还应设置 `ASTER_ENFORCE_AUTHENTICATION=true`。

## Agent 与子智能体

### Agent Profile

Agent Profile 管理接口为 `GET/POST/PATCH/DELETE /api/v1/agents`，以及 `POST /api/v1/agents/{id}/activate`。Profile 支持 `mode`（`chat`、`planning`、`execution`）、`modelId`、`systemPrompt`、`maxTurns`、`maxToolCalls`、`timeoutSeconds`、`maxDepth`、`enabled` 和 `active`，这些执行预算会持久化。聊天请求可以传 `agentId` 和 `mode`；不传时使用当前 active Agent Profile。Planning 模式不会向模型暴露工具，并要求输出结构化的执行计划；Execution 模式允许使用已启用工具。

### Sub-agent Profile

Sub-agent Profile 管理接口为 `GET/POST/PATCH/DELETE /api/v1/sub-agents`。每个子智能体可以独立配置 `mode`、`modelId`、`systemPrompt`、`maxTurns`、工具白名单 `allowedToolNames`、Skill 白名单 `skillIds`、`priority`、`costWeight`、`maxConcurrentRuns`、能力标签 `capabilityTags` 和 `enabled`。白名单会在模型请求和实际工具执行两处生效；并发上限会覆盖后台 Run、持续会话和恢复中的 Run。计划步骤可以填写 `subAgentId`，执行时由对应子智能体完成。`GET /api/v1/sub-agents/candidates?task=...` 会返回候选的可用性、当前负载、评分和命中原因，方便调试自适应分派。

### 后台执行

可以通过 `POST /api/v1/sub-agents/{id}/runs` 启动后台执行，接口立即返回 `runId`；随后使用 `GET /api/v1/runs/{id}` 查询状态，或订阅 `GET /api/v1/runs/{id}/events/stream` 获取历史回放和实时事件。后台运行支持 `POST /api/v1/runs/{id}/cancel` 真实中断当前模型线程，也支持对 `WAITING_APPROVAL` 的运行调用现有审批接口。MariaDB 会持久化运行状态、事件和异步请求元数据；应用重启后会自动恢复 `RUNNING` 的 Sub-agent Run，恢复时不保存或恢复请求 API Key，而是重新使用模型 Profile 的 Key。

### 持续会话

持续子智能体会话使用 `POST /api/v1/sub-agents/{id}/sessions` 创建，之后向 `POST /api/v1/sub-agents/sessions/{sessionId}/messages` 发送消息；会话消息复用同一个持久化 Conversation，每条消息仍然返回独立 `runId`，因此可以使用相同的 Run 查询、SSE、审批和取消接口。`GET /api/v1/sub-agents/sessions` 可列出会话，`POST /api/v1/sub-agents/sessions/{sessionId}/close` 关闭会话，关闭后的会话不能继续接收消息。

### 委派工具

当存在启用的 `execution` 子智能体时，主 Agent 会自动获得 `delegate_to_subagent` 虚拟工具。模型可以提交 `profileId` 和独立 `task`，子任务会复用当前 API Key 和模型路由，结果作为工具消息回传；启用 Run 持久化时会记录父子运行树，并同时校验父、子智能体的最大深度。子智能体内部触发工具审批时，审批会代理回父委派运行，批准父运行即可继续子任务并回到主 Agent。

## 计划

### 标准计划

计划接口为 `GET /api/v1/plans`、`GET /api/v1/plans/{id}`、`POST /api/v1/plans`、`POST /api/v1/plans/{id}/approve`、`POST /api/v1/plans/{id}/execute` 和 `POST /api/v1/plans/{id}/cancel`。Plan 创建时提交有序步骤、`dependsOn` 步骤编号和 `maxConcurrency`；需要人工确认的计划先处于 `draft`，审批后进入 `approved`，执行过程中会持久化每个步骤的 `pending/running/completed/failed/cancelled` 状态，并支持单步骤重试和满足依赖后的并行执行。依赖步骤完成结果会作为后续步骤的证据上下文传入。应用重启后，仍为 `RUNNING` 的 Plan 会复用根 Run，取消失效的子 Run，将中断中的步骤重新排队并继续执行；已经等待工具审批的步骤会保持等待，不会绕过审批。

### 自适应计划

自适应计划接口为 `POST /api/v1/plans/adaptive`。它会调用 Planning Agent 生成严格 JSON 步骤，服务端限制最大步骤数、校验结构和步骤依赖，并根据子智能体的名称、说明、工具和 Skill 能力做确定性匹配；匹配不到时回退到父 Agent。生成结果直接进入同一套审批和执行状态机。还支持 `POST /api/v1/plans/adaptive/stream`，流式返回 `planning_delta`、`planning_reasoning_delta`、`plan_created` 和 `done` 事件；生成步骤的 `maxAttempts` 会传递给执行器。

### 动态子智能体

自适应计划可以传 `allowDynamicSubAgents: true`。当已有 Worker 都无法匹配时，Planning Agent 可为步骤返回 Worker 描述，服务端会过滤不存在的工具/Skill，校验模型是否启用且支持工具调用，创建并持久化一个带优先级、成本权重、并发上限和能力标签的 `execution` Sub-agent Profile，再将步骤绑定到它。默认关闭，可在请求中显式开启。已有 Worker 会按任务 Token、工具/Skill/能力命中、模型匹配、优先级、模型输入/输出价格、模型健康/成功率/延迟、Worker 成本和当前负载进行可解释评分；引用不存在或已禁用模型的 Worker 会被标记为不可用并保留诊断原因。

## 记忆

记忆接口为 `GET /api/v1/memories`、`GET /api/v1/memories/search`、`POST /api/v1/memories` 和 `DELETE /api/v1/memories/{id}`。记忆按 `namespace + subjectKey` 隔离，当前聊天会以 `conversation + conversationId` 自动检索相关记忆并注入系统上下文；前端设置中的记忆页面可以添加和删除记忆。设置 `ASTER_MEMORY_AUTO_EXTRACT_ENABLED=true` 后，每次完成聊天会用模型提取少量持久化事实/偏好，自动过滤疑似密钥、密码和短期任务信息并去重；提取失败不会影响聊天结果。

工作区记忆保存在工作区根目录 `MEMORY.md`，用户记忆独立按租户和用户保存在 `ASTER_USER_MEMORY_ROOT`（默认 `~/.aster/users`）下。启用 MariaDB 时，`aster_memory` 保存记忆记录、来源和作用域等元数据，工作区目录下的 `.MEMORY.index.jsonl` 与 `.MEMORY.outbox.json` 保存索引和待同步操作；可读的 Markdown 正文仍是长期知识的主要载体。工作区和用户记忆分别通过 `GET/PUT /api/v1/workspaces/{id}/memory`、`.../memory/characters`、`.../memory/range` 和 `GET/PUT /api/v1/users/me/memory`、`.../memory/characters`、`.../memory/range` 读写，工作区还提供 `POST /api/v1/workspaces/{id}/memory/reindex` 重建索引。

记忆不会默认整份注入模型上下文。Agent 可用 `memory_outline`、`memory_read`、`memory_search` 按标题、字符页或关键词定位工作区 `MEMORY.md`，用 `user_memory_read`、`user_memory_search` 读取用户偏好；`skill_read_resource` 可按字节页读取已启用 Skill 的资源。前端按字符分页编辑，单页最多 4000 个 UTF-16 单元，并使用文档版本检查冲突；字符分页以流式方式读取，只在内存中保留请求页，但为计算文档哈希和字符总数，每次仍会扫描整个文件（上限 2 MB）。编辑操作仍会读取完整文件。内置存储的上下文原文搜索、回源和模型窗口以事件页扫描，单个超长事件仍需完整解码；普通会话搜索仍存在全量读取路径。插件存储必须提供稳定的会话生命周期标识，默认分页实现可能仍会全量读取。应用通过同一 MariaDB 工作区锁串行化托管记忆编辑和恢复，但外部编辑器或沙箱命令不参与该锁，可能产生并发冲突。服务整体仍仅支持单实例部署。

为避免浏览器文本框改变原有换行，包含 CRLF 的记忆页面在前端只读；如需编辑，可用外部编辑器处理。非 UTF-8 记忆文件会被拒绝读取，以免替换非法字节后再写回造成损坏。

记忆文件读取使用非阻塞、禁止跟随最终符号链接的打开方式，并在文件描述符上验证普通文件类型，避免被替换为管道时阻塞。当前安全读取支持 macOS 和 64 位 Linux 的 x86-64/ARM64；其他平台会拒绝读取而非降级为不安全的打开方式。外部进程若对文件原地并发写入，单次流式扫描仍不保证快照一致性。

MariaDB 保留策略清除过期会话内容和事件后，会保留不含标题或摘要的会话 ID 占位记录，防止旧请求指向同 ID 的新工作区。占位记录会持续占用少量数据库空间；该策略不会自动重复使用会话 ID。

## 运行追踪与恢复

### 接口

| 接口 | 方法 |
| --- | --- |
| 运行列表 / 详情 | `GET /api/v1/runs`, `GET /api/v1/runs/{id}` |
| 快照 / 事件 / 流 | `GET /api/v1/runs/{id}/snapshot`, `.../events`, `.../events/stream` |
| 运行树 / 取消 | `GET /api/v1/runs/{id}/tree`, `POST /api/v1/runs/{id}/cancel` |

### 数据持久化

启用 MariaDB 时，`aster_run_display_item` 保存有序的展示步骤，流式文本以不超过 16 KiB 的 UTF-8 内容块存于 `aster_run_content_block`；独立任务约每秒写入变更，步骤结束和终态时立即保存。SSE 增量只保存在有界进程内缓冲中，重连时先接收当前运行状态，再接收其后的增量；缓冲过期时重新获取状态。展示记录不作为模型上下文或 Agent 执行续体。旧版 `aster_run_stream_chunk` 已停用，不迁移旧数据。`aster_event_journal` 仍保存其他运行事件，但不再保存逐条模型文本增量。

### 恢复边界

当前恢复流程仅支持单应用实例：启动时会将残留的 `RUNNING` 聊天标记为中断，并保留已经提交的内容；不能在共享数据库上同时运行多个应用实例。网络重连从内存恢复最新内容及仍在产生的增量；进程中断后只能恢复最后一次成功保存的内容，正常情况下可能丢失约一秒，数据库写入异常时可能更多，也无法从原 token 恢复生成。机器断电保障取决于数据库和存储的同步落盘配置，尚需针对部署环境做断电测试。

`aster_chat_turn` 记录请求 ID；新会话的用户消息可通过稳定 ID 关联运行。轮次、用户消息和 Run 尚未处于同一事务，故不能将其描述为完整的 exactly-once 保证。

## 会话与工具

### 会话管理

同一个 `conversationId` 会复用最近的历史消息；不传时服务会创建新的会话 ID。会话管理接口：

| 操作 | 接口 |
| --- | --- |
| 创建会话并绑定工作空间 | `POST /api/v1/conversations`，请求体 `{"workspaceId":"..."}` |
| 列表 / 重命名 / 删除 | `GET/PATCH/DELETE /api/v1/conversations/{id}` |
| 搜索 | `GET /api/v1/conversations/search?query=...` |
| 工具管理 | `GET /api/v1/tools`, `PATCH /api/v1/tools/{name}` |

删除会话会写入删除事件，使会话及其消息不再显示；会话事件不会因此立即物理删除。工具管理请求体示例为 `{"enabled":false}`。`GET /api/v1/conversations` 返回的每条会话包含 `workspaceId`；左侧栏据此分组，未归属会话单独显示，不自动迁移到当前工作空间。

### 自定义工具与 MCP 恢复

自定义调试工具在启用 MariaDB 持久化时会保存名称、描述、JSON Schema、固定返回值和启用状态，重启后自动恢复；内置工具和已连接 MCP 工具仍由运行时负责注册。MCP Server 配置同样会保存，启用的 Server 会在应用启动后异步尝试恢复连接，失败不会阻塞应用启动；仍可显式调用 `POST /api/v1/mcp/servers/{id}/connect` 重试。

## 工作区与命令执行

### 文件工具

工作区文件工具是受控的真实执行适配器，默认关闭。启用后会注册 `workspace_list_files`、`workspace_read_file` 和 `workspace_write_file`；写工具是否真正可用由当前 Workspace Profile 的写入开关和当前用户的 workspace 角色共同决定。Workspace Profile 保存名称、目录、启用/激活状态、读写字节上限、进程超时/输出上限和命令白名单，启用 MariaDB 后保存到 `aster_workspace_profile`。工作区归属于 tenant，用户通过 `aster_workspace_member` 加入，一个用户可以加入多个工作区。生产配置通过 `ASTER_WORKSPACE_ROOT` 分配受控目录，普通用户不能把工作区指向宿主机任意路径。所有路径都必须位于当前 Profile 目录下；符号链接和绝对路径会被拒绝。写工具每次调用都会进入现有工具审批流程：

```bash
export ASTER_WORKSPACE_TOOLS_ENABLED=true
export ASTER_WORKSPACE_DIR=/path/to/sandbox
export ASTER_WORKSPACE_WRITE_ENABLED=true
export ASTER_WORKSPACE_MAX_READ_BYTES=1000000
export ASTER_WORKSPACE_MAX_WRITE_BYTES=1000000
```

### 命令执行

如果需要让 Agent 执行本地命令，可额外启用受控的 `workspace_exec` 工具。它只执行当前 Workspace Profile 命令白名单中的程序名，参数直接传给所选沙箱，不经过 shell 拼接；调用默认需要人工审批，并受 Profile 的超时和输出大小限制。生产默认使用 Docker 沙箱，容器内关闭网络、禁止提升权限、丢弃所有 capabilities，并限制内存、CPU、进程数和临时存储：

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

沙箱工作区默认允许进程写入。把 `ASTER_WORKSPACE_PROCESS_SANDBOX_READ_ONLY_WORKSPACE` 设为 `true` 后，Docker 会以只读方式挂载 `/workspace`，适合只读分析命令；需要写入时保持默认 `false`。

`ASTER_WORKSPACE_MAX_TOTAL_BYTES` 对托管文件写入进行容量预检，并在命令运行期间周期检查工作区大小；这不是文件系统级硬配额，高速并发写入可能在检查间隔内超出阈值。生产环境若需要严格防止磁盘占满，应在承载工作区的存储层另行设置硬配额和监控。

工作区根目录及其所有父目录必须由可信宿主管理员管理，不能允许租户或沙箱替换为符号链接；路径隔离不防护不可信宿主进程替换这些目录。

文件工具不是外部并发写入的事务：补丁在替换前会检查原文，但检查与替换之间仍可能被外部进程修改；替换文件也不保证保留 ACL、扩展属性或硬链接关系。新建补丁文件和普通文件写入在写失败时可能留下不完整文件。需要严格保护的数据应使用版本控制或备份，且避免并发编辑。

### Shell 执行

`shell_exec` 默认启用，用于支持管道、重定向和完整 `sh -c` 语法的命令。它与 `workspace_exec`、Git 和 LSP 一样必须经过同一个 `WorkspaceSandbox`，默认在 Docker 中执行；执行目录必须位于当前 Workspace Profile 内，且工作区和当前用户都需要写入权限。每次调用都需要审批（`FULL_ACCESS` 显式放行时例外），并受 Workspace 超时和输出上限约束。Docker 或沙箱配置不可用时默认 fail-closed，不会退回宿主机。只有显式设置 `ASTER_WORKSPACE_PROCESS_SANDBOX_MODE=host` 和 `ASTER_WORKSPACE_PROCESS_SANDBOX_ALLOW_HOST_EXECUTION=true`，且未启用认证时才允许开发用途的宿主执行。

沙箱挂载排除宿主工作区内的子挂载，Docker 无法保证时会拒绝执行。Git 与 LSP 检查无论工作区配置如何始终只读挂载；宿主开发模式也无法提供这两个检查工具。Java 诊断禁用注解处理器，Java 和 Python 的编译缓存写入临时目录。默认沙箱镜像不包含 Git 或语言工具链，使用对应功能需配置包含所需工具的可信沙箱镜像。

### 宿主机进程与 JVM 诊断边界

Docker 沙箱默认使用独立进程命名空间并关闭网络和 IPC，工作区只以 bind mount 形式暴露，因此容器内的 `ps`、`jps`、`jcmd`、`jstack` 或 `jstat` 看到的是沙箱进程，不能直接枚举或附加到宿主机上的 Java 进程。在 macOS 上使用 Docker Desktop 时，容器还运行在 Linux 虚拟机中，与 macOS 宿主进程进一步隔离；默认镜像也未必包含 JDK 诊断工具。当前运行时没有提供“宿主机 JVM 诊断”专用工具，因此 Agent 只能诊断沙箱内或挂载工作区内的文件和进程，不能把检查宿主机 JVM 当作现有 `shell_exec` 的能力。

这不是通过放开通用宿主机 Shell 就能安全解决的问题。需要诊断宿主机 JVM 时，应由管理员另外提供受控诊断通道，例如限定进程、固定只读操作、审批、超时、输出上限和审计日志；线程栈或堆数据可能包含敏感信息，堆转储和对象直方图还可能影响目标进程。常规文件、构建和测试命令继续留在沙箱。宿主开发模式仅用于明确配置的开发环境，不能作为默认运行方式。

### 管理接口

工作区管理接口为 `GET/POST /api/v1/workspaces`、`PATCH/DELETE /api/v1/workspaces/{id}`、`POST /api/v1/workspaces/{id}/activate`，成员管理为 `GET/POST /api/v1/workspaces/{id}/members` 和 `DELETE /api/v1/workspaces/{id}/members/{userId}`。工作区工具不允许通过 HTTP 直接绕过 Agent 审批执行；插件和 MCP 工具也继续复用统一的 `ToolRegistry`、白名单、审批和 Run Trace 边界。

## 上下文管理

### 窗口与裁剪

上下文窗口同时受 `ASTER_MAX_HISTORY_MESSAGES` 和 `ASTER_MAX_CONTEXT_TOKENS` 限制，按最新消息优先裁剪；长对话会在聊天前尝试生成分段交接摘要，摘要独立保存于会话记录并在读取上下文时临时注入，不会改写原始消息。`GET /api/v1/conversations/{id}/context` 和 `POST /api/v1/conversations/{id}/compact` 可查看和触发压缩；压缩后可使用 `context_search` 和 `context_read` 按原始消息回源。

摘要是有损的，不能保证包含每个原始细节；回源依赖原始消息仍在保留期内。模型未配置上下文窗口或精确 tokenizer 时，请求预算采用估算并保留余量，而非对所有模型提供绝对 token 上限保证。

回源分页时应在后续 `context_read` 调用传入首个结果的 `eventId` 作为 `expectedEventId`，以检测消息索引指向的事件变化。事件序号上界会排除扫描开始后的追加，但不构成数据库事务快照；发现清理导致扫描缺口时会报错要求重试。

### 会话操作接口

| 操作 | 接口 |
| --- | --- |
| 手动压缩 | `POST /api/v1/conversations/{id}/compact` |
| 查看上下文状态 | `GET /api/v1/conversations/{id}/context` |
| 消息回放 | `GET /api/v1/conversations/{id}/messages` |
| 消息搜索 | `GET /api/v1/conversations/{id}/search?query=...` |
| 分叉会话 | `POST /api/v1/conversations/{id}/fork` |

`GET /api/v1/conversations/{id}/context` 可查看当前消息数、估算 token 数和是否发生裁剪。摘要模型不可用时会回退到原有裁剪策略；默认使用兼容估算，Provider 可通过 `ModelTokenizer` 提供更精确的实现。分叉会复制消息和摘要，并继承源会话的 workspace ID。

### 调试工具

可以在设置中的工具页面添加调试工具。启用 MariaDB 持久化后，自定义工具的名称、描述、JSON Schema、固定返回值、启用状态和审批策略会保存并在重启后恢复；真正的业务执行工具通过插件或 MCP 接入。

## MCP

MCP Server 管理已经接入官方 Java SDK `0.17.0`，支持 `stdio`、`sse` 和 `streamable_http`。HTTP endpoint 填写服务地址，敏感参数使用 Credential Reference 或加密 Header/Environment 保存，不要把 Key 放进 URL。配置后通过 `POST /api/v1/mcp/servers/{id}/connect` 建立会话，工具会自动同步进统一的 ToolRegistry；`refresh`、`disconnect` 分别用于刷新工具和释放连接。MCP 还提供资源列表/读取、Prompt 列表/加载和 `GET /api/v1/mcp/servers/{id}/health` 健康接口，前端 MCP 面板可直接调试。资源订阅会保存到 `aster_mcp_resource_subscription`，重启后连接恢复时会重新订阅；删除 Server 会级联清理订阅。MCP 工具会以 `mcp_<server-id>_<tool-name>` 暴露，名称只使用模型兼容的字母、数字、下划线和连字符，避免不同 Server 同名冲突；Server 级审批策略会持久化并应用到同步工具。

## 插件

插件默认从 `plugins/` 加载，可通过 `ASTER_PLUGINS_DIR` 指定目录；插件通过 `META-INF/services/io.github.git13166956007.aster.plugin.AsterPlugin` 注册。

## Skills

Skills 使用文件系统目录，默认扫描项目根目录 `skills/`，也可以通过 `ASTER_SKILLS_DIR` 指定目录。每个 Skill 的入口文件是 `skills/<name>/SKILL.md`，支持简单 front matter；`version` 默认是 `0.1.0`，入口文件旁的普通文件会作为相对资源索引返回：

```markdown
---
name: Writing Style
description: Keep answers concise and structured.
version: 1.0.0
enabled: true
---

具体的 Agent 指令写在这里。启用后会追加到每次 Agent run 的 system prompt。
```

Skills 管理接口为 `GET /api/v1/skills`、`PATCH /api/v1/skills/{id}` 和 `POST /api/v1/skills/refresh`，前端的 `MCP`、`Skills` 入口也可以直接管理它们。外部 ZIP 包可通过 `POST /api/v1/skills/import/preview` 预览、通过 `POST /api/v1/skills/import?id=<id>` 导入（工作区 Skill 另传 `workspaceId`）；工作区 Skill 还可用 `POST /api/v1/skills/workspace?workspaceId=<id>` 直接创建，`POST /api/v1/skills/draft` 可生成待编辑草稿。

Skills 页面支持 ZIP 预览和导入。服务端限制上传和解压体积、文件数量与路径；导入包默认禁用，必须审查后手动启用。归档内脚本不会因安装或读取而自动执行；资源可通过页面或 `skill_read_resource` 按字节分页读取，单个资源最多读取 2 MB。创建、修改和删除租户 Skill 需要租户管理员角色；工作区 Skill 需要工作区所有者或管理员，并只向可访问该工作区的用户显示。默认租户沿用原 `skills/`；其他租户及工作区使用隔离目录和启用状态。系统内置的 `create_skill` 是只读指引；页面创建向导可调用默认模型生成可编辑的草稿，用户确认保存后才写入文件。

聊天输入 `/compact` 可以手动压缩当前会话，不受自动压缩阈值限制。压缩需要模型调用，原始消息保留；运行或工具调用未结束时应等待。服务端对已存在的活跃 Run 会拒绝操作，但与新 Run 并发启动之间目前没有全局原子互斥保证。

前端 `Skills` 入口还支持通过 `POST /api/v1/skills` 安装或更新受控的 `skills/<id>/SKILL.md`，以及通过 `DELETE /api/v1/skills/{id}` 卸载 Skill 包。ID 只允许安全目录名，正文上限为 1 MB；卸载会同时清理持久化启用状态。

启用 MariaDB 持久化后，Skill 的启用/禁用状态会保存到 `aster_skill_state`；Skill 正文和附属资源仍从 `ASTER_SKILLS_DIR` 读取，应用重启后不会自动执行远程或本地 Skill，只恢复配置状态。

当前默认使用 `deepseek-v4-flash`，内置了 `time_now` 工具。模型客户端是 OpenAI-compatible 的 DeepSeek Chat Completions 适配器，MCP 工具和本地工具都从同一个 `ToolRegistry` 边界进入 Agent Loop。

详细能力缺口和实施顺序见 [`docs/runtime-roadmap.md`](runtime-roadmap.md)。

如果 IDEA 没有自动识别 JDK，项目 SDK 和 Gradle JVM 选择 Java 17 或更高版本。
