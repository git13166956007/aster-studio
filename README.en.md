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

## Security and recovery

Defaults are intended for local development; complete multi-user isolation is not yet provided. Before exposing the application publicly or through Cloudflare Tunnel, configure authentication and authorization and review conversation data and tool permissions. Shell and workspace commands run in a Docker sandbox by default and can access or modify only mounted workspace files; the sandbox cannot read host processes or diagnose a host JVM by default.

Streaming content is normally persisted about once per second. A disconnected client can attempt to reconnect; after a process crash, only the last successfully saved content can be recovered. The current recovery flow supports one application instance. See the [runtime reference](docs/runtime-reference.en.md) for details.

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
