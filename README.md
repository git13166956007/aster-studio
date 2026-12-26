# Aster Studio

**简体中文** | [English](README.en.md)

Aster Studio 是一个基于 Java Agent Runtime 的本地智能体工作台，提供对话、模型与工具管理、运行记录和计划能力。

![Aster Studio 主界面](docs/assets/aster-studio-chat.png)

## 功能

- **智能对话**：流式回复、Markdown 渲染、推理和工具执行过程、回答重试与版本切换，以及按工作空间分组的会话。
- **工作模式**：Ask 回答问题，Plan 分析和规划，Build 按权限执行任务。
- **多模态**：支持图片和 UTF-8 文本附件；图片识别需要模型支持 Vision。
- **模型与扩展**：支持 Grok (xAI)、DeepSeek、OpenAI 及兼容模型（均复用 OpenAI 兼容接口层），以及 MCP、外部 ZIP Skills 和插件。
- **运行与计划**：查看执行过程和统计，创建、审批和执行计划。
- **数据持久化**：使用 MariaDB 保存会话、配置、运行记录和工作空间记忆元数据；工作空间与个人长期记忆以 `MEMORY.md` 为主，支持分页读取、搜索和流式重连。

前端使用 React、TypeScript 和 Vite，后端使用 Java 17、Spring Boot 和 Gradle。

## 环境要求

- JDK 17；项目自带 Gradle Wrapper。
- Node.js 22.12 或更高版本，以及 npm。
- Docker 和 Docker Compose，或可访问的 MariaDB。

## 快速开始

以下命令从项目根目录执行。数据库、后端和前端分别启动。

### 1. 启动数据库

```bash
docker compose up -d mariadb
```

默认地址为 `127.0.0.1:3307/aster`，本地开发账号和密码见 [docker-compose.yml](docker-compose.yml)。数据库默认存放在 `../venus/mariadb/aster-studio/data`。

### 2. 启动后端

```bash
./gradlew bootRun
```

后端默认监听 `18080` 端口，可访问 [健康检查](http://localhost:18080/api/v1/health)。如果 Gradle 使用了错误的 Java 版本，请将 `JAVA_HOME` 或 IDE 的 Gradle JVM 设置为 JDK 17。

### 3. 启动前端

在另一个终端执行：

```bash
cd frontend-react
npm ci
npm run dev
```

打开 [http://localhost:5174](http://localhost:5174)，在 **设置 → 模型** 中配置并启用模型，然后开始对话。

## 使用 Grok

Aster Studio 内置了 `xai` 模型供应商预设，直接复用现有的 OpenAI 兼容 HTTP 客户端接入 xAI API。

### 1. 准备 xAI API Key

前往 [xAI Console](https://console.x.ai/) 获取 API Key。请勿将真实密钥提交到仓库。

### 2. 在界面中选择 Grok (xAI) Preset

打开 [http://localhost:5174](http://localhost:5174)，进入 **设置 → 模型**，点击 **Grok (xAI) Preset**（或在 **New Model** 中将 Provider 选择为 **Grok (xAI)**），确认以下字段：

- **Provider**：`xai`
- **Base URL**：`https://api.x.ai/v1`
- **Model ID**：手动填写你账户可用的模型 ID（例如 `grok-4.7`，具体以账户可用模型为准；可用列表可通过 `GET https://api.x.ai/v1/models` 查询）
- **API Key**：填入你的 xAI API Key
- **能力开关**：默认开启 `Streaming` 与 `Tools`；`Vision` 默认关闭，仅在确认所选模型支持图像输入后开启

保存后点击 **Activate** 设为当前激活模型。

![Grok (xAI) 模型预设配置页](docs/assets/aster-studio-grok-preset.png)

### 3. 通过环境变量配置（可选）

也可以在后端启动前导出以下占位配置（示例见 [.env.example](.env.example)，不会自动加载）：

```bash
export ASTER_MODEL_PROVIDER=xai
export XAI_API_KEY=your-xai-api-key
export XAI_BASE_URL=https://api.x.ai/v1
export XAI_MODEL=grok-4.7
```

### 4. 验证配置

在模型卡片上点击 **Test** 测试连通性，或返回聊天界面发送一条简单消息（例如 `Reply with OK.`）确认回复正常。

### 当前已知限制

- 已通过本地 Mock 服务自动化测试（覆盖请求路径、鉴权头、模型 ID、流式 SSE 解析、工具调用数据结构、Vision 开关校验及错误处理）。
- **尚未完成真实 xAI 账号联调**：特定 Grok 模型上的流式响应细节、工具调用稳定性、推理字段与 Vision 识别能力仍待使用真实 API Key 验证。
- 本项目为独立的开源本地工作台，不代表 xAI 或 Grok 官方认可或背书。

## 常用配置

配置示例见 [.env.example](.env.example)。该文件不会自动加载，需要将所需变量设置到后端进程环境中。

| 用途 | 配置 |
| --- | --- |
| 连接已有数据库 | `ASTER_DB_URL`、`ASTER_DB_USER`、`ASTER_DB_PASSWORD` |
| 修改后端端口 | `SERVER_PORT`，默认 `18080` |
| 修改前端代理目标 | `VITE_API_TARGET`，默认 `http://127.0.0.1:18080` |
| 配置默认模型 | `ASTER_MODEL_PROVIDER`、`ASTER_MODEL_BASE_URL`、`ASTER_MODEL_NAME`、`ASTER_MODEL_API_KEY`（兼容 `DEEPSEEK_*` 与 `XAI_*`） |
| 关闭数据库持久化 | `ASTER_PERSISTENCE_ENABLED=false`；数据仅保存在内存中 |

启用持久化时请妥善保管主密钥，以便重启后读取加密的模型和 MCP 凭据。旧版数据库表不会自动迁移，请确认现有数据库结构与当前版本兼容。

## 测试与构建

```bash
# 后端测试
./gradlew test

# 前端 Lint 与构建
cd frontend-react
npm ci
npm run lint
npm run build
```

前端构建产物位于 `frontend-react/dist/`。

## 安全与多租户隔离

Aster Studio 内置面向 B 端多租户与多用户场景的核心安全治理能力：

- **用户级隔离与可见性**：会话支持 `owner_user_id` 与可见性控制（`PRIVATE` 仅自己 / `WORKSPACE` 工作区共享 / `TENANT` 租户共享），并在查询、搜索、附件和运行控制接口上校验归属与工作区成员资格；支持通过 `PATCH /api/v1/conversations/{id}/visibility` 调整。
- **多级 RBAC 角色体系**：支持 `super_admin`、`admin`、`tenant_admin`、`workspace_admin`、`auditor` 与 `user`。审计员可只读查看与导出审计日志及配额明细；租户管理员与工作区管理员可跨用户审批运行中的高危工具调用（双人信息均写入审计日志）。
- **运行时与沙箱隔离**：MCP 连接、工具、订阅与重连状态按租户完全隔离；支持 `ASTER_REQUIRE_DOCKER_SANDBOX=true` 强制启用 Docker 沙箱（禁用宿主机回退）。
- **三级配额与成本治理**：支持按 `租户 → 工作区 → 用户` 统计与限制每日 Token 与费用（`GET /api/v1/quotas/breakdown`）。
- **DLP 数据防泄露与审计合规**：支持按租户配置 `OFF` / `REDACT` / `BLOCK` 策略检测密钥、身份证、手机号、邮箱与自定义正则（输入与工具输出均会检查）；审计日志支持后端 CSV/JSON 导出（`GET /api/v1/audit/export`）及异步 SIEM Webhook 转发（`ASTER_AUDIT_SIEM_WEBHOOK_URL`）。
- **无状态多副本基础能力**：启用持久化时，会话级工具审批通过 MariaDB（`aster_session_approval`）跨实例共享；附件存储支持本地或 S3/MinIO 兼容对象存储（`ASTER_STORAGE_TYPE=s3`）。

默认本地配置为单人免认证模式（`ASTER_ENFORCE_AUTHENTICATION=false`）。对外开放或用于多团队生产环境前，请务必启用认证（API Key 或 OIDC）、配置 `ASTER_REQUIRE_DOCKER_SANDBOX=true`、TLS 与对象存储。

流式内容通常约每秒持久化一次；网络断开后可尝试重连，进程异常退出时只能恢复最后一次成功保存的内容。更多细节见[运行时参考](docs/runtime-reference.md)。

## 文档

- [运行时参考](docs/runtime-reference.md)：模型、API、安全、持久化、工具和扩展配置。
- [架构说明](docs/architecture.md)：运行时、插件、Agent 和会话边界。
- [工作空间 Markdown 记忆](docs/workspace-markdown-memory.md)：当前实现、文件格式和后续设计。
- [能力路线图](docs/runtime-roadmap.md)：当前能力及后续规划。
- [聊天持久化与恢复](docs/chat-resume-without-event-stream.md)：数据分工、断线和故障恢复边界。
- [内核审计](docs/kernel-audit.md)：已有实现和待验证事项。
- [功能开发计划](FUNCTIONAL_DEVELOPMENT_PLAN.md)：优先级和验收标准。

## 许可证

[Apache License 2.0](LICENSE)
