# 架构说明

**简体中文** | [English](architecture.en.md)

本文描述当前实现边界；具体接口和配置见[运行时参考](runtime-reference.md)。

## 组成

```mermaid
flowchart LR
    UI["React / Vite 界面"] -->|"HTTP / SSE"| API["Spring Boot API"]
    API --> Runtime["AsterRuntime 插件宿主"]
    API --> Agent["AgentLoop 执行编排"]
    Runtime --> Scope["Scope / 插件 / 事件总线"]
    Agent --> Model["模型"]
    Agent --> Tools["工具 / MCP / Skills"]
    Agent --> Context["会话 / 上下文 / 记忆"]
    Agent --> Runs["Run / 审批 / 计划 / 子 Agent"]
    Context --> Store[("MariaDB / 内存存储")]
    Runs --> Store
```

`AsterRuntime` 是插件宿主，插件通过 `Scope` 管理服务、事件订阅和清理动作。`AgentLoop` 编排模型、工具和审批；Spring Boot 负责装配服务并提供 HTTP / SSE 接口。前端负责对话、配置和运行过程展示。

运行时提供 `RuntimeServices` 动态服务查找桥接，但当前代码中长生命周期的 Spring 组件仍使用构造时持有的依赖；不能据此认定运行中热替换对所有组件都已生效。

## 会话与运行数据

| 数据 | 职责 |
| --- | --- |
| `aster_conversation`、`aster_session_event` | 会话元数据和有序会话事件；模型历史从会话事件投影读取。 |
| `aster_chat_turn`、`aster_run` | 客户端请求标识、关联 Run、运行状态和结果。 |
| `aster_run_display_item`、`aster_run_content_block` | 推理、正文和工具等展示内容；不作为 Agent 执行续体。 |
| `aster_agent_continuation` | 工具审批后继续执行所需的上下文。 |
| `aster_retry_version` | 原始问题事件与同一问题的重试分支关联；重试分支本身仍是独立会话。 |
| `aster_event_journal` | 其他运行时事件；不保存逐条模型流式文本增量。 |

```mermaid
flowchart LR
    Request["用户提交"] --> Turn["aster_chat_turn<br/>请求标识"]
    Request --> Session["aster_conversation<br/>aster_session_event"]
    Turn --> Run["aster_run<br/>状态与结果"]
    Run --> Display["aster_run_display_item<br/>展示步骤"]
    Display --> Blocks["aster_run_content_block<br/>流式内容块"]
    Run --> Continuation["aster_agent_continuation<br/>审批续体"]
    Session --> Context["模型上下文"]
    Display --> History["历史展示"]
    Blocks --> History
```

图中的连线表示关联或用途，不代表这些记录在同一个事务中创建。

会话事件与会话元数据相关写入使用数据库事务；请求轮次、用户消息及 Run 创建尚未合并到同一事务。会话删除写入删除事件，逻辑上隐藏会话，不等同于立即物理删除事件数据。

重试会以目标用户消息之前的会话事件创建分支，并保留原会话和原回答。分支关联记录和分支创建在同一个会话存储事务中完成；目标问题本身被复制到新分支，后续消息不会带入。历史分支使用当前模型、记忆和工具配置重建上下文，不保证还原旧配置。带附件历史的重试目前被拒绝，直到附件具备独立的生命周期。

运行中的 SSE 增量保留在有界进程内缓冲；展示文本以分块方式定期持久化。断线、重启及写入边界详见[聊天内容持久化与断线恢复](chat-resume-without-event-stream.md)。当前恢复流程按单实例设计。

## 工作空间、会话与记忆

工作空间属于租户，用户通过成员表加入，一个用户可以访问多个工作空间。前端左侧栏按会话的 `workspaceId` 分组；切换当前工作空间只影响之后新建的会话和工具上下文，不会改写已有会话的归属。旧会话没有工作空间绑定时单独显示，不自动迁移。

长期记忆按作用域拆分：工作区记忆位于 `<workspace>/MEMORY.md`，个人记忆按租户和用户保存在 `ASTER_USER_MEMORY_ROOT` 下。模型按需通过 `memory_outline`、`memory_read`、`memory_search` 和 `user_memory_*` 渐进读取，不把整份文档默认注入上下文。启用 MariaDB 时，数据库保存记忆元数据、来源、索引和待同步操作；Markdown 正文仍是用户可直接查看和编辑的知识视图。多主题文件、语义合并和向量检索仍属于后续方案，见[工作空间 Markdown 记忆方案](workspace-markdown-memory.md)。

## 数据库初始化

Docker Compose 在全新数据目录首次启动时执行 `docker/mariadb/init/001_schema.sql`；应用的 MariaDB Store 也会按需创建表和检查部分字段。项目不再使用 Flyway，旧版表名不会自动迁移。变更 schema 时应同时检查初始化 SQL 与 Store 实现。

## 安全与边界

默认配置面向本地开发。项目提供 API Key、可选 OIDC、租户上下文、审计和工具审批等组件，但完整的多用户隔离和多实例故障接管尚未完成端到端验收。主密钥用于保护已保存的模型及 MCP 凭据，应在重启和部署时保持可用。

命令执行默认使用 Docker 沙箱，工作区以 bind mount 暴露，容器具有独立进程命名空间并关闭网络与 IPC。该隔离边界不提供宿主机进程视图，因此当前不能通过沙箱内命令诊断宿主机 JVM。宿主机诊断需要单独的受控工具，不应通过默认放开通用宿主机 Shell 实现；具体限制见[运行时参考](runtime-reference.md)。

Java 根包名为 `io.github.git13166956007.aster`。更多风险和验证状态见[内核审计](kernel-audit.md)。
