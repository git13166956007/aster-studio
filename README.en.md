# Aster Studio

[Chinese](README.md) | **English**

Aster Studio is a local AI agent workspace built on a Java Agent Runtime. It provides chat, model and tool management, run history, and planning.

![Aster Studio main interface](docs/assets/aster-studio-chat.png)

## Features

- **Chat:** streaming responses, Markdown, reasoning and tool execution displays, answer retries with version switching, and conversations grouped by workspace.
- **Modes:** Ask answers questions, Plan analyzes and plans, and Build executes tasks within configured permissions.
- **Multimodal input:** images and UTF-8 text attachments; image understanding requires a vision-capable model.
- **Models and extensions:** Grok (xAI), DeepSeek, OpenAI, and OpenAI-compatible providers (via a shared OpenAI-compatible client), plus MCP, external ZIP Skills, and plugins.
- **Runs and plans:** inspect execution and statistics, and create, approve, and execute plans.
- **Persistence:** MariaDB stores conversations, configuration, run records, and workspace memory metadata; workspace and personal long-term memory live primarily in `MEMORY.md`, with paged reads, search, and stream reconnection.

The frontend uses React, TypeScript, and Vite; the backend uses Java 17, Spring Boot, and Gradle.

## Requirements

- JDK 17; the Gradle Wrapper is included.
- Node.js 22.12 or later and npm.
- Docker and Docker Compose, or an accessible MariaDB instance.

## Quick start

Run the following commands from the project root. Start the database, backend, and frontend separately.

### 1. Start the database

```bash
docker compose up -d mariadb
```

The default address is `127.0.0.1:3307/aster`; local development credentials are in [docker-compose.yml](docker-compose.yml). The default data directory is `../venus/mariadb/aster-studio/data`.

### 2. Start the backend

```bash
./gradlew bootRun
```

The backend listens on port `18080` by default. Check its [health endpoint](http://localhost:18080/api/v1/health). If Gradle uses the wrong Java version, set `JAVA_HOME` or the IDE's Gradle JVM to JDK 17.

### 3. Start the frontend

In another terminal:

```bash
cd frontend-react
npm ci
npm run dev
```

Open [http://localhost:5174](http://localhost:5174), configure and enable a model under **Settings → Models**, and start a conversation.

## Use with Grok

Aster Studio includes a built-in `xai` provider preset that connects to the xAI API by reusing the shared OpenAI-compatible HTTP client.

### 1. Prepare an xAI API key

Create an API key in the [xAI Console](https://console.x.ai/). Do not commit real keys to the repository.

### 2. Select the Grok (xAI) preset in the UI

Open [http://localhost:5174](http://localhost:5174), go to **Settings → Models**, click **Grok (xAI) Preset** (or choose **Grok (xAI)** in the Provider dropdown), and verify:

- **Provider:** `xai`
- **Base URL:** `https://api.x.ai/v1`
- **Model ID:** enter a model ID enabled on your xAI account (for example, `grok-4.7`; availability depends on your xAI account and can be checked via `GET https://api.x.ai/v1/models`)
- **API Key:** your xAI API key
- **Capabilities:** `Streaming` and `Tools` default to on; `Vision` defaults to off until you enable it for a vision-capable model

Save the model and click **Activate**.

![Grok (xAI) model preset configuration](docs/assets/aster-studio-grok-preset.png)

### 3. Configure via environment variables (optional)

You can also export placeholders before starting the backend (see [.env.example](.env.example); the file is not loaded automatically):

```bash
export ASTER_MODEL_PROVIDER=xai
export XAI_API_KEY=your-xai-api-key
export XAI_BASE_URL=https://api.x.ai/v1
export XAI_MODEL=grok-4.7
```

### 4. Verify the configuration

Click **Test** on the model card to check connectivity, or return to the chat view and send a short prompt (such as `Reply with OK.`).

### Known limitations

- Verified with local mock HTTP tests covering endpoint routing, Bearer authentication, model ID serialization, streaming SSE parsing, tool-call payloads, vision flag guards, and error handling.
- **Live xAI account testing is still pending:** streaming details, tool-calling behavior on specific Grok models, reasoning fields, and Vision have not yet been verified against a real xAI account.
- Aster Studio is an independent open-source project and is not affiliated with or endorsed by xAI or Grok.

## Common configuration

See [.env.example](.env.example) for examples. This file is not loaded automatically; export the settings needed by the backend process.

| Purpose | Setting |
| --- | --- |
| Connect to an existing database | `ASTER_DB_URL`, `ASTER_DB_USER`, `ASTER_DB_PASSWORD` |
| Change backend port | `SERVER_PORT`, default `18080` |
| Change frontend proxy target | `VITE_API_TARGET`, default `http://127.0.0.1:18080` |
| Configure default model | `ASTER_MODEL_PROVIDER`, `ASTER_MODEL_BASE_URL`, `ASTER_MODEL_NAME`, `ASTER_MODEL_API_KEY` (also compatible with `DEEPSEEK_*` and `XAI_*`) |
| Disable database persistence | `ASTER_PERSISTENCE_ENABLED=false`; data remains in memory only |

Keep the master key safe when persistence is enabled so encrypted model and MCP credentials remain readable after a restart. Old database tables are not migrated automatically; check compatibility before using an existing database.

## Test and build

```bash
# Backend tests
./gradlew test

# Frontend lint and build
cd frontend-react
npm ci
npm run lint
npm run build
```

Frontend build output is in `frontend-react/dist/`.

## Security and Multi-Tenant Isolation

Aster Studio includes core security and governance features for multi-tenant, multi-user deployments:

- **User-level isolation and visibility:** conversations track `owner_user_id` and visibility (`PRIVATE`, `WORKSPACE`, or `TENANT`) with ownership and workspace membership checks across list, search, attachment, and run endpoints. Update visibility via `PATCH /api/v1/conversations/{id}/visibility`.
- **Multi-level RBAC:** supports `super_admin`, `admin`, `tenant_admin`, `workspace_admin`, `auditor`, and `user` roles. Auditors get read-only access to audit logs, exports, and quota breakdowns. Tenant and workspace admins can approve pending member tool calls with both requester and approver recorded in the audit trail.
- **Runtime and sandbox isolation:** MCP connections, tools, subscriptions, and reconnect timers are isolated per tenant. Set `ASTER_REQUIRE_DOCKER_SANDBOX=true` to fail fast if Docker sandbox mode is not active.
- **Three-tier quota governance:** track and cap daily tokens and estimated USD cost across `Tenant → Workspace → User` (`GET /api/v1/quotas/breakdown`).
- **DLP and audit compliance:** configurable per-tenant `OFF` / `REDACT` / `BLOCK` policies scan prompts and tool outputs for secrets, PII, and custom regexes. Audit logs support server-side CSV/JSON export (`GET /api/v1/audit/export`) and optional async SIEM webhook forwarding (`ASTER_AUDIT_SIEM_WEBHOOK_URL`).
- **Stateless multi-replica primitives:** per-session tool approvals persist to MariaDB (`aster_session_approval`) when persistence is enabled, and attachment storage supports local disk or S3/MinIO-compatible object storage (`ASTER_STORAGE_TYPE=s3`).

Local defaults run with authentication disabled (`ASTER_ENFORCE_AUTHENTICATION=false`) for single-user development. Before exposing the service publicly or to multiple teams, enable authentication (API keys or OIDC), set `ASTER_REQUIRE_DOCKER_SANDBOX=true`, and configure TLS and object storage.

Streaming content is normally persisted about once per second; a disconnected client can attempt to reconnect, and after a process crash only the last successfully saved content can be recovered. See the [runtime reference](docs/runtime-reference.en.md) for details.

## Documentation

- [Runtime reference](docs/runtime-reference.en.md): models, APIs, security, persistence, tools, and extensions.
- [Architecture](docs/architecture.en.md): runtime, plugins, agents, and session boundaries.
- [Workspace Markdown memory](docs/workspace-markdown-memory.md): current implementation, file format, and future design.
- [Runtime roadmap](docs/runtime-roadmap.en.md): current capabilities and plans.
- [Chat persistence and recovery](docs/chat-resume-without-event-stream.en.md): data ownership and recovery boundaries.
- [Kernel audit](docs/kernel-audit.en.md): implementations and outstanding verification.
- [Functional development plan](FUNCTIONAL_DEVELOPMENT_PLAN.en.md): priorities and acceptance criteria.

## License

[Apache License 2.0](LICENSE)
