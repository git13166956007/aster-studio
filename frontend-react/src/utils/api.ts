import { authHeaders, notifyAuthRequired } from "@/utils/auth";

export type Json = Record<string, any>;

export type AuthMe = {
  authenticated: boolean;
  userId: string;
  tenantId: string;
  roles: string[];
  isAdmin?: boolean;
  isWorkspaceAdmin?: boolean;
  isAuditor?: boolean;
  isSuperAdmin?: boolean;
};

export type TenantUser = {
  userId: string;
  tenantId: string;
  roles: string[];
};

export type DlpPolicy = {
  tenantId: string;
  mode: "OFF" | "REDACT" | "BLOCK";
  detectSecrets: boolean;
  detectPii: boolean;
  customPatterns: string[];
  updatedAt?: string;
};

export type ApiKeyRecord = {
  keyHash: string;
  keyPreview: string;
  userId: string;
  tenantId: string;
  roles: string[];
  enabled: boolean;
  createdAt?: string;
  updatedAt?: string;
};

export type AuditEventRecord = {
  id?: string | number;
  timestamp?: string;
  createdAt?: string;
  userId?: string;
  tenantId?: string;
  action?: string;
  resourceType?: string;
  resourceId?: string;
  outcome?: string;
  detail?: string;
};

export type PluginDetail = {
  id: string;
  version?: string;
  description?: string;
  dynamic?: boolean;
  dependencies?: string[];
};

export type SubAgentSummary = {
  id: string;
  name: string;
  mode?: string;
  modelId?: string | null;
  systemPrompt?: string;
  enabled?: boolean;
  capabilityTags?: string[];
  allowedToolNames?: string[];
  maxTurns?: number;
  priority?: number;
};

export type TeamTaskSummary = {
  id: string;
  teamId: string;
  title: string;
  description?: string;
  assignedTo?: string | null;
  status: string;
  priority: number;
  dependsOnTaskId?: string | null;
  resultText?: string | null;
};

export type TeamMessageRecord = {
  id: string;
  from: string;
  to: string;
  subject: string;
  content: string;
  sentAt: string;
};

export type WebhookRecord = {
  id: string;
  url: string;
  eventFilter: string;
  channel: string;
  enabled: boolean;
  maxRetries: number;
  secretConfigured?: boolean;
};

export type ScheduledJobRecord = {
  id: string;
  name: string;
  prompt: string;
  cronExpression: string;
  mode: string;
  enabled: boolean;
  lastRunAt?: string | null;
  lastRunId?: string | null;
  lastStatus?: string | null;
};

export type HookRuleRecord = {
  id: string;
  name: string;
  event: string;
  toolPattern: string;
  argumentPattern?: string | null;
  action: string;
  targetUrl?: string | null;
  message?: string | null;
  enabled: boolean;
};

export type ConversationSearchItem = {
  conversationId: string;
  title?: string;
  snippet?: string;
  eventId?: string;
};

export class StreamInterruptedError extends Error {
  constructor() { super("连接中断，正在恢复运行进度"); this.name = "StreamInterruptedError"; }
}

export class HttpResponseError extends Error {
  readonly status: number;
  constructor(status: number, message: string) { super(message); this.name = "HttpResponseError"; this.status = status; }
}

export type ChatResponse = {
  message?: string;
  answer?: string;
  conversationId?: string;
  runId?: string;
  trace?: TraceEvent[];
  pendingApproval?: Json | null;
};

export type TraceEvent = {
  type?: string;
  name?: string;
  content?: string;
  reasoningContent?: string;
  arguments?: any;
  result?: any;
};

export type ConversationSummary = {
  id: string;
  title: string;
  messageCount: number;
  updatedAt: string;
  workspaceId?: string | null;
  ownerUserId?: string | null;
  visibility?: "PRIVATE" | "WORKSPACE" | "TENANT";
};

export type ConversationContext = {
  conversationId: string;
  messageCount: number;
  estimatedTokens: number;
  maxTokens: number;
  truncated: boolean;
};

export type ConversationTodo = {
  id: string;
  conversationId: string;
  listName: string;
  text: string;
  done: boolean;
  inProgress?: boolean;
  position: number;
};

export type ConversationMessage = {
  eventId?: string | null;
  runId?: string | null;
  role: "user" | "assistant" | "tool" | string;
  content: string;
  reasoningContent?: string;
  toolCallId?: string;
  toolCalls?: Array<{
    id: string;
    name: string;
    arguments?: any;
  }>;
  attachments?: AttachmentSummary[];
};

export type ModelSummary = {
  id: string;
  name?: string;
  provider: string;
  model: string;
  enabled?: boolean;
  active?: boolean;
  apiKeyConfigured?: boolean;
  contextWindow?: number;
  failoverPolicy?: string;
  baseUrl?: string;
  supportsTools?: boolean;
  supportsStreaming?: boolean;
  supportsVision?: boolean;
  timeoutSeconds?: number;
  requestOptionsJson?: string | null;
  fallbackModelId?: string | null;
  temperature?: number | null;
  topP?: number | null;
  maxTokens?: number | null;
  frequencyPenalty?: number | null;
  presencePenalty?: number | null;
  inputPricePerMillionTokens?: number | null;
  outputPricePerMillionTokens?: number | null;
};

export type ModelUsage = { modelId: string; requestCount: number; promptTokens: number; completionTokens: number;
  totalTokens: number; estimatedCostUsd: number; lastUsedAt?: string | null; cachedPromptTokens?: number };

export type DualModelRoutingConfig = {
  planningModelId?: string | null;
  executionModelId?: string | null;
  escalateToPlanningOnFailure?: boolean;
};

export type RunFileDiff = {
  relativePath: string;
  existedBefore: boolean;
  addedLines: number;
  removedLines: number;
  unifiedDiff: string;
};

export type WorktreeInfo = {
  path: string;
  head?: string | null;
  branch?: string | null;
};

export type WorkspaceRuleEntry = {
  path: string;
  scope?: string | null;
  sizeBytes: number;
  content: string;
  truncated: boolean;
};

export type TenantQuota = {
  tenantId: string;
  dailyTokenLimit: number;
  dailyCostLimitUsd: number;
  tokensUsedToday: number;
  costUsedTodayUsd: number;
  usageDate: string;
  updatedAt?: string;
};

export type ScopedQuota = {
  tenantId: string;
  scopeType: "TENANT" | "WORKSPACE" | "USER";
  scopeId: string;
  dailyTokenLimit: number;
  dailyCostLimitUsd: number;
  tokensUsedToday: number;
  costUsedTodayUsd: number;
  usageDate: string;
  updatedAt?: string;
};

export type QuotaBreakdown = {
  tenant: TenantQuota;
  workspaces: ScopedQuota[];
  users: ScopedQuota[];
};

export type ToolSummary = {
  name: string;
  description?: string;
  enabled?: boolean;
  source?: string;
  removable?: boolean;
  parameters?: any;
  approvalRequired?: boolean;
  result?: string;
};

export type McpSummary = {
  id: string;
  name: string;
  transport: string;
  endpoint?: string;
  command?: string;
  arguments?: string[];
  enabled?: boolean;
  status?: string;
  approvalRequired?: boolean;
  credentialRef?: string | null;
};

export type SkillSummary = {
  id: string;
  name: string;
  description?: string;
  enabled?: boolean;
  version?: string;
  content?: string;
  source?: "builtin" | "tenant" | "workspace";
  resources?: string[];
};

export type MemorySummary = {
  id: string;
  content: string;
  memoryType: string;
  importance?: number;
};

export type AttachmentSummary = {
  fileId: string;
  name: string;
  size: number;
  contentType?: string;
};

export type WorkspaceSummary = {
  id: string;
  name: string;
  directory: string;
  active?: boolean;
  enabled?: boolean;
  writeEnabled?: boolean;
  maxReadBytes?: number;
  ownerUserId?: string;
  kind?: string;
};

export type WorkspaceMemoryDocument = {
  workspaceId: string;
  path: string;
  version: string;
  characters: number;
  totalLines: number;
  startLine: number;
  endLine: number;
  hasMore: boolean;
  content: string;
};

export type MemoryCharacterPage = {
  version: string;
  offset: number;
  nextOffset: number;
  totalCharacters: number;
  hasMore: boolean;
  content: string;
};

export type TeamSummary = {
  id: string;
  name: string;
  goal?: string;
  memberProfileIds?: string[];
  maxConcurrentTasks?: number;
};

export type RunSummary = {
  id: string;
  kind: string;
  status: string;
  error?: string | null;
  errorText?: string;
  conversationId?: string | null;
  parentRunId?: string | null;
  startedAt?: string;
  completedAt?: string | null;
  output?: string | null;
  planId?: string | null;
  modelId?: string | null;
  agentId?: string | null;
};

export type RunEventEnvelope = {
  id: number;
  event: {
    id: number;
    runId: string;
    type: string;
    payload: string;
    createdAt?: string;
    endAt?: string | null;
  };
};

export type RunEventRecord = RunEventEnvelope["event"];

export type RunSnapshot = {
  runId: string;
  conversationId?: string | null;
  status: string;
  version: number;
  text: string;
  reasoning: string;
  steps: Array<{
    type: string;
    name?: string | null;
    content?: string | null;
    toolCallId?: string | null;
    createdAt?: string | null;
  }>;
  updatedAt?: string | null;
};

export type PlanSummary = {
  id: string;
  title?: string;
  goal?: string;
  status?: string;
  createdAt?: string;
  updatedAt?: string;
  steps?: Array<{ id?: string; stepNo?: number; title?: string; detail?: string; instruction?: string;
    status?: string; result?: string | null; dependsOn?: number[] }>;
};

export type AgentSummary = {
  id: string;
  name: string;
  mode?: string;
  modelId?: string | null;
  systemPrompt?: string;
  maxTurns?: number;
  enabled?: boolean;
  active?: boolean;
};

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await fetch(path, {
    ...options,
    headers: { "Content-Type": "application/json", ...authHeaders(), ...(options.headers || {}) },
  });
  if (response.status === 401) notifyAuthRequired();
  if (!response.ok) {
    const text = await response.text().catch(() => "");
    let message = text || `HTTP ${response.status}`;
    try {
      const payload = JSON.parse(text);
      message = String(payload.message || payload.error || message);
    } catch { /* Non-JSON error responses remain readable. */ }
    throw new HttpResponseError(response.status, message);
  }
  const text = await response.text();
  return (text.trim() ? JSON.parse(text) : undefined) as T;
}

function jsonBody(body: unknown): RequestInit {
  return { method: "POST", body: JSON.stringify(body) };
}

async function consumeEventStream(
  response: Response,
  onEvent: (event: string, data: any) => void,
  idleTimeoutMs = 0,
): Promise<boolean> {
  if (response.status === 401) notifyAuthRequired();
  if (!response.ok || !response.body) {
    const text = await response.text().catch(() => "");
    let message = text || `HTTP ${response.status}`;
    try {
      const payload = JSON.parse(text);
      message = String(payload.message || payload.error || message);
    } catch { /* Preserve non-JSON errors. */ }
    throw new HttpResponseError(response.status, message);
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let finished = false;
  const dispatch = (block: string) => {
    let eventName = "message";
    const dataLines: string[] = [];
    for (const line of block.split(/\r?\n/)) {
      if (line.startsWith("event:")) eventName = line.slice(6).trim();
      if (line.startsWith("data:")) dataLines.push(line.slice(5));
    }
    if (dataLines.length === 0) return;
    const raw = dataLines.join("\n");
    let data: any = raw;
    try {
      data = JSON.parse(raw);
    } catch {
    }
    onEvent(eventName, data);
    if (eventName === "done" || eventName === "error") finished = true;
  };

  while (!finished) {
    let chunk: ReadableStreamReadResult<Uint8Array>;
    let watchdog: ReturnType<typeof window.setTimeout> | undefined;
    try {
      chunk = idleTimeoutMs > 0
        ? await Promise.race([
            reader.read(),
            new Promise<ReadableStreamReadResult<Uint8Array>>((_, reject) => {
              watchdog = window.setTimeout(() => reject(new StreamInterruptedError()), idleTimeoutMs);
            }),
          ])
        : await reader.read();
    }
    catch (error) {
      void reader.cancel().catch(() => {});
      if ((error as { name?: string })?.name === "AbortError") throw error;
      throw new StreamInterruptedError();
    } finally {
      if (watchdog !== undefined) window.clearTimeout(watchdog);
    }
    const { value, done } = chunk;
    buffer += decoder.decode(value || new Uint8Array(), { stream: !done });
    const blocks = buffer.split(/\r?\n\r?\n/);
    buffer = blocks.pop() || "";
    for (const block of blocks) dispatch(block);
    if (done) break;
  }
  buffer += decoder.decode();
  if (buffer.trim()) dispatch(buffer);
  return finished;
}

async function consumeEventStreamWithRetry(
  path: string | (() => string),
  init: RequestInit,
  onEvent: (event: string, data: any) => void,
) {
  for (let attempt = 0; !init.signal?.aborted; attempt += 1) {
    try {
      const response = await fetch(typeof path === "function" ? path() : path, init);
      const complete = await consumeEventStream(response, onEvent, 30000);
      if (complete) return;
    } catch (error) {
      if ((error as { name?: string })?.name === "AbortError") return;
      if (error instanceof HttpResponseError && error.status >= 400 && error.status < 500) throw error;
    }
    await new Promise((resolve) => window.setTimeout(resolve, Math.min(1000 * (attempt + 1), 5000)));
  }
}

export const api = {
  health: () => request<{ pluginCount?: number }>("/api/v1/health"),
  metrics: () => request<Record<string, any>>("/api/v1/metrics"),

  chat: (message: string, options: Json = {}) =>
    request<ChatResponse>("/api/v1/chat", jsonBody({ message, ...options })),

  chatStream: async (
    message: string,
    options: Json,
    onEvent: (event: string, data: any) => void,
    signal?: AbortSignal,
  ) => {
    let response: Response;
    try { response = await fetch("/api/v1/chat/stream", {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "text/event-stream", ...authHeaders() },
      body: JSON.stringify({ message, ...options }),
      signal,
    }); } catch (error) {
      if ((error as { name?: string })?.name === "AbortError") throw error;
      throw new StreamInterruptedError();
    }
    if (!await consumeEventStream(response, onEvent, 35000)) throw new StreamInterruptedError();
  },
  retryVersions: (conversationId: string, eventId: string) =>
    request<Array<{ conversationId: string; questionEventId: string }>>(
      `/api/v1/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(eventId)}/versions`),
  retryStream: async (conversationId: string, eventId: string, options: Json,
    onEvent: (event: string, data: any) => void, signal?: AbortSignal) => {
    const path = `/api/v1/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(eventId)}/retry/stream`;
    let receivedReady = false;
    for (let attempt = 0; attempt < 2; attempt += 1) {
      try {
        let response: Response;
        try { response = await fetch(path, {
          method: "POST", headers: { "Content-Type": "application/json", Accept: "text/event-stream", ...authHeaders() },
          body: JSON.stringify(options), signal,
        }); } catch (error) {
          if ((error as { name?: string })?.name === "AbortError") throw error;
          throw new StreamInterruptedError();
        }
        const complete = await consumeEventStream(response, (event, data) => {
          if (event === "ready") receivedReady = true;
          onEvent(event, data);
        }, 35000);
        if (!complete) throw new StreamInterruptedError();
        return;
      } catch (error) {
        if (!(error instanceof StreamInterruptedError)) throw error;
        if (receivedReady || attempt === 1) throw new StreamInterruptedError();
      }
    }
  },
  approveRun: (id: string, approved: boolean, apiKey?: string, scope?: "once" | "session" | "always") =>
    request<ChatResponse>(`/api/v1/runs/${id}/approval`, jsonBody({ approved, apiKey, scope: scope || "once" })),
  approveRunStream: async (
    id: string,
    approved: boolean,
    apiKey: string | undefined,
    onEvent: (event: string, data: any) => void,
    signal?: AbortSignal,
    scope?: "once" | "session" | "always",
  ) => {
    let response: Response;
    try { response = await fetch(`/api/v1/runs/${id}/approval/stream`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "text/event-stream", ...authHeaders() },
      body: JSON.stringify({ approved, apiKey, scope: scope || "once" }),
      signal,
    }); } catch (error) {
      if ((error as { name?: string })?.name === "AbortError") throw error;
      throw new StreamInterruptedError();
    }
    if (!await consumeEventStream(response, onEvent, 35000)) throw new StreamInterruptedError();
  },

  uploadAttachment: async (conversationId: string, file: File) => {
    const form = new FormData();
    form.append("file", file);
    const response = await fetch(`/api/v1/conversations/${conversationId}/attachments`, {
      method: "POST",
      headers: { ...authHeaders() },
      body: form,
    });
    if (response.status === 401) notifyAuthRequired();
    if (!response.ok) {
      const text = await response.text().catch(() => "");
      let message = text || `HTTP ${response.status}`;
      try { const payload = JSON.parse(text); message = payload.message || payload.error || message; } catch { /* text response */ }
      throw new Error(message);
    }
    return response.json() as Promise<AttachmentSummary>;
  },

  conversations: () => request<ConversationSummary[]>("/api/v1/conversations?limit=200"),
  createConversation: async (workspaceId: string) => {
    try {
      return await request<{ id: string }>("/api/v1/conversations", jsonBody({ workspaceId }));
    } catch (error) {
      if (error instanceof HttpResponseError && error.status === 405)
        throw new HttpResponseError(405, "当前后端版本不支持新建会话，请更新并重启后端服务。");
      throw error;
    }
  },
  conversationMessages: (id: string) =>
    request<ConversationMessage[]>(`/api/v1/conversations/${id}/messages`),
  conversationContext: (id: string, modelId: string) =>
    request<ConversationContext>(`/api/v1/conversations/${encodeURIComponent(id)}/context${modelId ? `?modelId=${encodeURIComponent(modelId)}` : ""}`),
  compactConversation: (id: string, modelId: string) =>
    request<{ compacted: boolean; estimatedTokens: number; maxTokens: number; beforeEstimatedTokens: number }>(
      `/api/v1/conversations/${encodeURIComponent(id)}/compact`, jsonBody({ modelId: modelId || null })),
  deleteConversation: (id: string) =>
    request<unknown>(`/api/v1/conversations/${id}`, { method: "DELETE" }),

  models: () => request<ModelSummary[]>("/api/v1/models"),
  modelRouting: () => request<DualModelRoutingConfig>("/api/v1/models/routing"),
  updateModelRouting: (body: DualModelRoutingConfig) =>
    request<DualModelRoutingConfig>("/api/v1/models/routing", { method: "PUT", body: JSON.stringify(body) }),
  modelUsage: (id: string) => request<ModelUsage>(`/api/v1/models/${encodeURIComponent(id)}/usage`),
  createModel: (body: Json) => request<ModelSummary>("/api/v1/models", jsonBody(body)),
  updateModel: (id: string, body: Json) =>
    request<ModelSummary>(`/api/v1/models/${id}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    }),
  deleteModel: (id: string) =>
    request<unknown>(`/api/v1/models/${id}`, { method: "DELETE" }),
  activateModel: (id: string) =>
    request<unknown>(`/api/v1/models/${id}/activate`, { method: "POST" }),
  testModel: (id: string, apiKey: string) =>
    request<{ ok?: boolean; content?: string; message?: string }>(
      `/api/v1/models/${id}/test`,
      jsonBody({ apiKey, prompt: "Hello" }),
    ),

  tools: () => request<ToolSummary[]>("/api/v1/tools"),
  createTool: (body: Json) => request<ToolSummary>("/api/v1/tools", jsonBody(body)),
  updateTool: (name: string, body: Json) =>
    request<ToolSummary>(`/api/v1/tools/${encodeURIComponent(name)}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    }),
  deleteTool: (name: string) =>
    request<unknown>(`/api/v1/tools/${encodeURIComponent(name)}`, { method: "DELETE" }),

  mcpServers: () => request<McpSummary[]>("/api/v1/mcp/servers"),
  createMcp: (body: Json) => request<McpSummary>("/api/v1/mcp/servers", jsonBody(body)),
  updateMcp: (id: string, body: Json) =>
    request<McpSummary>(`/api/v1/mcp/servers/${id}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    }),
  deleteMcp: (id: string) =>
    request<unknown>(`/api/v1/mcp/servers/${id}`, { method: "DELETE" }),
  connectMcp: (id: string) =>
    request<unknown>(`/api/v1/mcp/servers/${id}/connect`, { method: "POST" }),
  disconnectMcp: (id: string) =>
    request<unknown>(`/api/v1/mcp/servers/${id}/disconnect`, { method: "POST" }),

  skills: (workspaceId?: string) => request<SkillSummary[]>(`/api/v1/skills${workspaceId ? `?workspaceId=${encodeURIComponent(workspaceId)}` : ""}`),
  createSkill: (body: Json) => request<SkillSummary>("/api/v1/skills", jsonBody(body)),
  draftSkill: (goal: string, modelId?: string) =>
    request<{ content: string }>("/api/v1/skills/draft", jsonBody({ goal, modelId: modelId || null })),
  createWorkspaceSkill: (workspaceId: string, body: Json) =>
    request<SkillSummary>(`/api/v1/skills/workspace?workspaceId=${encodeURIComponent(workspaceId)}`, jsonBody(body)),
  updateSkill: (id: string, body: Json, workspaceId?: string) =>
    request<SkillSummary>(`/api/v1/skills/${encodeURIComponent(id)}${workspaceId ? `?workspaceId=${encodeURIComponent(workspaceId)}` : ""}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    }),
  deleteSkill: (id: string, workspaceId?: string) =>
    request<unknown>(`/api/v1/skills/${encodeURIComponent(id)}${workspaceId ? `?workspaceId=${encodeURIComponent(workspaceId)}` : ""}`, { method: "DELETE" }),
  refreshSkills: () => request<unknown>("/api/v1/skills/refresh", { method: "POST" }),
  previewSkillArchive: (file: File) => {
    const body = new FormData(); body.append("file", file);
    return request<{ files: string[]; containsScripts: boolean; instructions: string }>("/api/v1/skills/import/preview", { method: "POST", body, headers: {} });
  },
  importSkillArchive: (id: string, file: File, workspaceId?: string) => {
    const body = new FormData(); body.append("file", file);
    const workspace = workspaceId ? `&workspaceId=${encodeURIComponent(workspaceId)}` : "";
    return request<SkillSummary>(`/api/v1/skills/import?id=${encodeURIComponent(id)}${workspace}`, { method: "POST", body, headers: {} });
  },
  skillResource: (id: string, path: string, offset: number, workspaceId?: string) =>
    request<{ text: string | null; base64: string; nextOffset: number; hasMore: boolean; truncated: boolean }>(
      `/api/v1/skills/${encodeURIComponent(id)}/resources?path=${encodeURIComponent(path)}&offset=${offset}${workspaceId ? `&workspaceId=${encodeURIComponent(workspaceId)}` : ""}`),

  memories: (namespace: string, subjectKey: string) =>
    request<MemorySummary[]>(
      `/api/v1/memories?namespace=${encodeURIComponent(namespace)}&subjectKey=${encodeURIComponent(subjectKey)}`,
    ),

  workspaceMemory: (workspaceId: string, offset = 0, limit = 1200) =>
    request<WorkspaceMemoryDocument>(
      `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/memory?offset=${offset}&limit=${limit}`,
    ),
  workspaceMemoryCharacters: (workspaceId: string, offset = 0, version?: string) =>
    request<MemoryCharacterPage>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/memory/characters?offset=${offset}&limit=4000${version ? `&version=${encodeURIComponent(version)}` : ""}`),
  replaceWorkspaceMemoryCharacters: (workspaceId: string, version: string, start: number, end: number, content: string) =>
    request<MemoryCharacterPage>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/memory/characters`, {
      method: "PUT", body: JSON.stringify({ version, start, end, content }),
    }),
  userMemoryCharacters: (offset = 0, version?: string) =>
    request<MemoryCharacterPage>(`/api/v1/users/me/memory/characters?offset=${offset}&limit=4000${version ? `&version=${encodeURIComponent(version)}` : ""}`),
  replaceUserMemoryCharacters: (version: string, start: number, end: number, content: string) =>
    request<MemoryCharacterPage>("/api/v1/users/me/memory/characters", {
      method: "PUT", body: JSON.stringify({ version, start, end, content }),
    }),
  saveWorkspaceMemory: (workspaceId: string, version: string, content: string) =>
    request<WorkspaceMemoryDocument>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/memory`, {
      method: "PUT",
      body: JSON.stringify({ version, content }),
    }),
  replaceWorkspaceMemoryRange: (
    workspaceId: string, version: string, startLine: number, endLine: number, content: string,
  ) =>
    request<WorkspaceMemoryDocument>(
      `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/memory/range`,
      { method: "PUT", body: JSON.stringify({ version, startLine, endLine, content }) },
    ),
  userMemory: (offset = 0, limit = 1200) =>
    request<WorkspaceMemoryDocument>(
      `/api/v1/users/me/memory?offset=${offset}&limit=${limit}`,
    ),
  saveUserMemory: (version: string, content: string) =>
    request<WorkspaceMemoryDocument>("/api/v1/users/me/memory", {
      method: "PUT",
      body: JSON.stringify({ version, content }),
    }),
  replaceUserMemoryRange: (
    version: string, startLine: number, endLine: number, content: string,
  ) =>
    request<WorkspaceMemoryDocument>("/api/v1/users/me/memory/range", {
      method: "PUT",
      body: JSON.stringify({ version, startLine, endLine, content }),
    }),

  workspaces: () => request<WorkspaceSummary[]>("/api/v1/workspaces"),
  activeWorkspace: () => request<WorkspaceSummary>("/api/v1/workspaces/active"),
  createWorkspace: (body: Json) => request<WorkspaceSummary>("/api/v1/workspaces", jsonBody(body)),
  updateWorkspace: (id: string, body: Json) =>
    request<WorkspaceSummary>(`/api/v1/workspaces/${encodeURIComponent(id)}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    }),
  activateWorkspace: (id: string) =>
    request<WorkspaceSummary>(`/api/v1/workspaces/${encodeURIComponent(id)}/activate`, { method: "POST" }),
  workspaceMembers: (id: string) =>
    request<Array<{ workspaceId: string; userId: string; role: string }>>(
      `/api/v1/workspaces/${encodeURIComponent(id)}/members`,
    ),
  addWorkspaceMember: (id: string, userId: string, role: string) =>
    request<unknown>(`/api/v1/workspaces/${encodeURIComponent(id)}/members`, {
      method: "POST",
      body: JSON.stringify({ userId, role }),
    }),
  removeWorkspaceMember: (id: string, userId: string) =>
    request<unknown>(`/api/v1/workspaces/${encodeURIComponent(id)}/members/${encodeURIComponent(userId)}`, {
      method: "DELETE",
    }),
  workspaceUsage: () => request<Record<string, number>>("/api/v1/workspaces/usage"),
  worktrees: (workspaceId: string) =>
    request<WorktreeInfo[]>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/worktrees`),
  createWorktree: (workspaceId: string, taskName: string) =>
    request<WorktreeInfo>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/worktrees`, jsonBody({ taskName })),
  worktreeDiff: (workspaceId: string, name: string) =>
    request<{ name: string; diff: string }>(
      `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/worktrees/${encodeURIComponent(name)}/diff`),
  removeWorktree: (workspaceId: string, name: string, deleteBranch = true) =>
    request<unknown>(
      `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/worktrees/${encodeURIComponent(name)}?deleteBranch=${deleteBranch}`,
      { method: "DELETE" }),
  teams: () => request<TeamSummary[]>("/api/v1/teams"),
  createTeam: (body: Json) => request<TeamSummary>("/api/v1/teams", jsonBody(body)),
  deleteTeam: (teamId: string) => request<unknown>(`/api/v1/teams/${encodeURIComponent(teamId)}`, { method: "DELETE" }),
  teamTasks: (teamId: string) => request<TeamTaskSummary[]>(`/api/v1/teams/${encodeURIComponent(teamId)}/tasks`),
  createTeamTask: (teamId: string, body: Json) =>
    request<TeamTaskSummary>(`/api/v1/teams/${encodeURIComponent(teamId)}/tasks`, jsonBody(body)),
  claimTeamTask: (teamId: string, memberId: string) =>
    request<{ task: TeamTaskSummary; claimed: boolean }>(`/api/v1/teams/${encodeURIComponent(teamId)}/tasks/claim`, jsonBody({ memberId })),
  completeTeamTask: (teamId: string, taskId: string, result: string) =>
    request<TeamTaskSummary>(`/api/v1/teams/${encodeURIComponent(teamId)}/tasks/${encodeURIComponent(taskId)}/complete`, jsonBody({ result })),
  failTeamTask: (teamId: string, taskId: string, reason: string) =>
    request<TeamTaskSummary>(`/api/v1/teams/${encodeURIComponent(teamId)}/tasks/${encodeURIComponent(taskId)}/fail`, jsonBody({ reason })),
  sendTeamMessage: (teamId: string, body: Json) =>
    request<unknown>(`/api/v1/teams/${encodeURIComponent(teamId)}/messages`, jsonBody(body)),
  drainTeamMessages: (teamId: string, profileId: string, max = 20) =>
    request<TeamMessageRecord[]>(`/api/v1/teams/${encodeURIComponent(teamId)}/messages/drain`, jsonBody({ profileId, max: String(max) })),

  authMe: () => request<AuthMe>("/api/v1/auth/me"),
  authUsers: () => request<TenantUser[]>("/api/v1/auth/users"),
  apiKeys: () => request<ApiKeyRecord[]>("/api/v1/auth/api-keys"),
  createApiKey: (userId: string, roles: string[]) =>
    request<{ apiKey: string; keyHash: string; keyPreview: string; userId: string; tenantId: string; roles: string[] }>(
      "/api/v1/auth/api-keys", jsonBody({ userId, roles })),
  revokeApiKey: (keyHash: string) =>
    request<unknown>(`/api/v1/auth/api-keys/${encodeURIComponent(keyHash)}`, { method: "DELETE" }),

  dlpPolicy: () => request<DlpPolicy>("/api/v1/dlp/policy"),
  updateDlpPolicy: (body: { mode: "OFF" | "REDACT" | "BLOCK"; detectSecrets: boolean; detectPii: boolean; customPatterns: string[] }) =>
    request<DlpPolicy>("/api/v1/dlp/policy", { method: "PUT", body: JSON.stringify(body) }),

  auditEvents: () => request<AuditEventRecord[]>("/api/v1/audit"),
  auditExportCsv: async (filters?: { outcome?: string; userId?: string; action?: string }) => {
    const params = new URLSearchParams({ format: "csv" });
    if (filters?.outcome && filters.outcome !== "ALL") params.set("outcome", filters.outcome);
    if (filters?.userId) params.set("userId", filters.userId);
    if (filters?.action) params.set("action", filters.action);
    const response = await fetch(`/api/v1/audit/export?${params.toString()}`, {
      headers: { ...authHeaders() },
    });
    if (!response.ok) throw new Error(`导出失败（HTTP ${response.status}）`);
    return response.text();
  },

  hooks: () => request<HookRuleRecord[]>("/api/v1/hooks"),
  createHook: (body: Json) => request<HookRuleRecord>("/api/v1/hooks", jsonBody(body)),
  updateHook: (id: string, body: Json) =>
    request<HookRuleRecord>(`/api/v1/hooks/${encodeURIComponent(id)}`, { method: "PATCH", body: JSON.stringify(body) }),
  deleteHook: (id: string) =>
    request<unknown>(`/api/v1/hooks/${encodeURIComponent(id)}`, { method: "DELETE" }),

  webhooks: () => request<WebhookRecord[]>("/api/v1/webhooks"),
  createWebhook: (body: Json) => request<WebhookRecord>("/api/v1/webhooks", jsonBody(body)),
  deleteWebhook: (id: string) =>
    request<unknown>(`/api/v1/webhooks/${encodeURIComponent(id)}`, { method: "DELETE" }),
  testWebhook: (id: string) =>
    request<unknown>(`/api/v1/webhooks/${encodeURIComponent(id)}/test`, { method: "POST" }),

  schedules: () => request<ScheduledJobRecord[]>("/api/v1/schedules"),
  createSchedule: (body: Json) => request<ScheduledJobRecord>("/api/v1/schedules", jsonBody(body)),
  updateSchedule: (id: string, body: Json) =>
    request<ScheduledJobRecord>(`/api/v1/schedules/${encodeURIComponent(id)}`, { method: "PATCH", body: JSON.stringify(body) }),
  deleteSchedule: (id: string) =>
    request<unknown>(`/api/v1/schedules/${encodeURIComponent(id)}`, { method: "DELETE" }),
  runScheduleNow: (id: string) =>
    request<ScheduledJobRecord>(`/api/v1/schedules/${encodeURIComponent(id)}/run`, { method: "POST" }),

  pluginDetails: () => request<PluginDetail[]>("/api/v1/plugins/details"),
  loadPlugins: () => request<string[]>("/api/v1/plugins/load", { method: "POST" }),
  reloadPlugins: () => request<string[]>("/api/v1/plugins/reload", { method: "POST" }),
  unloadPlugins: () => request<string[]>("/api/v1/plugins/unload", { method: "POST" }),

  renameConversation: (id: string, title: string) =>
    request<ConversationSummary>(`/api/v1/conversations/${encodeURIComponent(id)}`, {
      method: "PATCH", body: JSON.stringify({ title }),
    }),
  updateConversationVisibility: (id: string, visibility: "PRIVATE" | "WORKSPACE" | "TENANT") =>
    request<ConversationSummary>(`/api/v1/conversations/${encodeURIComponent(id)}/visibility`, {
      method: "PATCH", body: JSON.stringify({ visibility }),
    }),
  forkConversation: (id: string, title?: string) =>
    request<{ conversationId: string; sourceConversationId: string }>(
      `/api/v1/conversations/${encodeURIComponent(id)}/fork`, jsonBody({ title: title || null })),
  searchConversations: (query: string, limit = 20) =>
    request<ConversationSearchItem[]>(`/api/v1/conversations/search?query=${encodeURIComponent(query)}&limit=${limit}`),
  reindexWorkspaceMemory: (workspaceId: string) =>
    request<unknown>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/memory/reindex`, { method: "POST" }),
  runs: (conversationId?: string) => request<RunSummary[]>(
    conversationId ? `/api/v1/runs?conversationId=${encodeURIComponent(conversationId)}` : "/api/v1/runs",
  ),
  run: (id: string) => request<RunSummary>(`/api/v1/runs/${id}`),
  conversationTodos: (conversationId: string) =>
    request<ConversationTodo[]>(`/api/v1/conversations/${encodeURIComponent(conversationId)}/todos`),
  pendingApproval: (id: string) =>
    request<{ toolCallId?: string; toolName: string; arguments?: any }>(`/api/v1/runs/${id}/approval/pending`),
  runEvents: (id: string) => request<RunEventRecord[]>("/api/v1/runs/" + id + "/events"),
  runDiff: (id: string) => request<RunFileDiff[]>(`/api/v1/runs/${encodeURIComponent(id)}/diff`),
  rewindRun: (id: string, path?: string) =>
    request<{ runId: string; relativePath?: string; restoredFiles: string[]; deletedFiles: string[] }>(
      path
        ? `/api/v1/runs/${encodeURIComponent(id)}/rewind?path=${encodeURIComponent(path)}`
        : `/api/v1/runs/${encodeURIComponent(id)}/rewind`,
      { method: "POST" },
    ),
  steerRun: (id: string, message: string) =>
    request<{ runId: string; accepted: boolean; state: string }>(
      `/api/v1/runs/${encodeURIComponent(id)}/steer`,
      { method: "POST", body: JSON.stringify({ message }) },
    ),
  workspaceFiles: (query = "", workspaceId?: string, limit = 50) => {
    const params = new URLSearchParams();
    if (query) params.set("q", query);
    if (workspaceId) params.set("workspaceId", workspaceId);
    params.set("limit", String(limit));
    return request<string[]>(`/api/v1/workspaces/files?${params.toString()}`);
  },
  workspaceRules: (workspaceId?: string) =>
    request<WorkspaceRuleEntry[]>(
      workspaceId
        ? `/api/v1/workspaces/rules?workspaceId=${encodeURIComponent(workspaceId)}`
        : "/api/v1/workspaces/rules",
    ),
  runTree: (id: string) => request<RunSummary[]>(`/api/v1/runs/${encodeURIComponent(id)}/tree`),
  quota: () => request<TenantQuota>("/api/v1/quotas"),
  updateQuota: (body: { dailyTokenLimit: number; dailyCostLimitUsd: number }) =>
    request<TenantQuota>("/api/v1/quotas", { method: "PUT", body: JSON.stringify(body) }),
  quotaBreakdown: () => request<QuotaBreakdown>("/api/v1/quotas/breakdown"),
  updateWorkspaceQuota: (workspaceId: string, body: { dailyTokenLimit: number; dailyCostLimitUsd: number }) =>
    request<ScopedQuota>(`/api/v1/quotas/workspaces/${encodeURIComponent(workspaceId)}`, {
      method: "PUT", body: JSON.stringify(body),
    }),
  updateUserQuota: (userId: string, body: { dailyTokenLimit: number; dailyCostLimitUsd: number }) =>
    request<ScopedQuota>(`/api/v1/quotas/users/${encodeURIComponent(userId)}`, {
      method: "PUT", body: JSON.stringify(body),
    }),
  runSnapshot: (id: string) => request<RunSnapshot>(`/api/v1/runs/${id}/snapshot`),
  subscribeRunEvents: (
    id: string,
    cursor: () => number,
    onEvent: (event: RunEventEnvelope) => void,
    signal: AbortSignal,
    onSnapshot: (snapshot: { events: RunEventRecord[]; version: number; status: string }) => void,
  ) =>
    (async () => {
      let lastCursor = cursor();
      const base = `/api/v1/runs/${id}/events/stream`;
      await consumeEventStreamWithRetry(
        () => `${base}?after=${cursor()}`,
        {
          headers: { Accept: "text/event-stream", ...authHeaders() },
          signal,
        },
        (event, data) => {
          if (event === "run_snapshot") {
            const snapshot = data as { events: RunEventRecord[]; version: number; status: string };
            lastCursor = snapshot.version;
            onSnapshot(snapshot);
          }
          if (event === "run_event") {
            const envelope = data as RunEventEnvelope;
            if ((envelope.id ?? 0) <= lastCursor) return;
            lastCursor = envelope.id ?? lastCursor;
            onEvent(envelope);
          }
          if (event === "reset") throw new HttpResponseError(410, "运行记录已归档，需要重新加载");
          if (event === "done" || event === "error") return;
        },
      );
    })(),
  cancelRun: (id: string) =>
    request<unknown>(`/api/v1/runs/${id}/cancel`, { method: "POST" }),

  plans: () => request<PlanSummary[]>("/api/v1/plans"),
  approvePlan: (id: string) => request<PlanSummary>(`/api/v1/plans/${id}/approve`, { method: "POST" }),
  executePlan: (id: string) => request<PlanSummary>(`/api/v1/plans/${id}/execute`, { method: "POST" }),
  cancelPlan: (id: string) => request<PlanSummary>(`/api/v1/plans/${id}/cancel`, { method: "POST" }),
  editPlan: (id: string, body: Json) => request<PlanSummary>(`/api/v1/plans/${id}`, { method: "PATCH", body: JSON.stringify(body) }),
  agents: () => request<AgentSummary[]>("/api/v1/agents"),
  createAgent: (body: Json) => request<AgentSummary>("/api/v1/agents", jsonBody(body)),
  updateAgent: (id: string, body: Json) =>
    request<AgentSummary>(`/api/v1/agents/${encodeURIComponent(id)}`, { method: "PATCH", body: JSON.stringify(body) }),
  activateAgent: (id: string) =>
    request<AgentSummary>(`/api/v1/agents/${encodeURIComponent(id)}/activate`, { method: "POST" }),
  deleteAgent: (id: string) =>
    request<unknown>(`/api/v1/agents/${encodeURIComponent(id)}`, { method: "DELETE" }),
  subAgents: () => request<SubAgentSummary[]>("/api/v1/sub-agents"),
  createSubAgent: (body: Json) => request<SubAgentSummary>("/api/v1/sub-agents", jsonBody(body)),
  updateSubAgent: (id: string, body: Json) =>
    request<SubAgentSummary>(`/api/v1/sub-agents/${encodeURIComponent(id)}`, { method: "PATCH", body: JSON.stringify(body) }),
  deleteSubAgent: (id: string) =>
    request<unknown>(`/api/v1/sub-agents/${encodeURIComponent(id)}`, { method: "DELETE" }),
};
