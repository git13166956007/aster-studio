import { Fragment, useCallback, useEffect, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { Check, Copy, Download, FileText, Pencil, RefreshCcw, Sparkles, TerminalIcon } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Item,
  ItemActions,
  ItemContent,
  ItemDescription,
  ItemMedia,
  ItemTitle,
} from "@/components/ui/item";
import { ChatComposer } from "@/components/ChatComposer";
import { RecordedFileTree } from "@/components/ai-elements/file-tree";
import { TodoChecklist } from "@/components/TodoChecklist";
import {
  Conversation,
  ConversationContent,
  ConversationScrollButton,
} from "@/components/ai-elements/conversation";
import {
  Message,
  MessageAction,
  MessageActions,
  MessageContent,
  MessageResponse,
} from "@/components/ai-elements/message";
import {
  ChainOfThought,
  ChainOfThoughtContent,
  ChainOfThoughtHeader,
  ChainOfThoughtStep,
} from "@/components/ai-elements/chain-of-thought";
import {
  api,
  HttpResponseError,
  StreamInterruptedError,
  type AgentSummary,
  type AttachmentSummary,
  type ConversationContext,
  type ConversationTodo,
  type ModelSummary,
  type RunEventRecord,
  type RunSummary,
  type SkillSummary,
  type ToolSummary,
} from "@/utils/api";
import { formatElapsed, matchReasoningTimings, matchRunTimings, matchToolTimings, timestamp } from "@/utils/run-timing";
import { restoreRunErrors } from "@/utils/restore-run-errors";
import { parseToolEvent, pendingToolIndex } from "@/utils/tool-events";
import { prepareMessageDraft } from "@/utils/message-actions";
import { agentMode, type AgentMode } from "@/utils/agent-mode";
import { Suggestion, Suggestions } from "@/components/ai-elements/suggestion";

type ChatStatus = "ready" | "submitted" | "streaming" | "error";

type ChatMessage = {
  id: string;
  eventId?: string;
  role: "user" | "assistant";
  content: string;
  error?: boolean;
  steps?: ProcessStep[];
  startedAt?: number;
  completedAt?: number;
  runId?: string;
  running?: boolean;
  requestMode?: AgentMode;
  attachments?: AttachmentSummary[];
};

type ProcessStep = {
  id: string;
  kind: "reasoning" | "progress" | "tool";
  label: string;
  description?: string;
  arguments?: any;
  result?: string | null;
  denied?: boolean;
  startedAt?: number;
  completedAt?: number;
  streaming?: boolean;
};

type PendingTurnText = {
  messageId: string;
  text: string;
  reasoningId: string | null;
  hadToolCall: boolean;
};

function completeToolStep(steps: ProcessStep[] | undefined, data: { name?: string; result?: string | null }): ProcessStep[] {
  const result = [...(steps || [])];
  const index = result.findLastIndex((step) => step.kind === "tool" && step.result == null
    && (data?.name == null || step.label === data.name));
  if (index >= 0) result[index] = { ...result[index], result: data?.result ?? "", completedAt: Date.now() };
  return result;
}

function publishedArtifacts(steps: ProcessStep[] | undefined): AttachmentSummary[] {
  const files = new Map<string, AttachmentSummary>();
  for (const step of steps || []) {
    if (step.kind !== "tool" || step.label !== "publish_artifact" || !step.result) continue;
    try {
      const result = JSON.parse(step.result);
      const file = result?.attachment;
      if (result?.type === "chat_artifact" && typeof file?.fileId === "string"
          && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(file.fileId)
          && typeof file.name === "string" && typeof file.contentType === "string") {
        files.set(file.fileId, file as AttachmentSummary);
      }
    } catch { /* An incomplete or failed tool result is not an artifact. */ }
  }
  return [...files.values()];
}

function ArtifactList({ files }: { files: AttachmentSummary[] }) {
  if (!files.length) return null;
  return <div className="flex max-w-full flex-wrap gap-3">
    {files.map((file) => {
      const url = `/api/v1/attachments/${encodeURIComponent(file.fileId)}`;
      return <div key={file.fileId} className="max-w-full overflow-hidden rounded-xl border border-slate-200 bg-white">
        {file.contentType?.startsWith("image/") && <a href={url} target="_blank" rel="noreferrer" title={`查看 ${file.name}`}>
          <img src={url} alt={file.name} loading="lazy" className="block max-h-[420px] max-w-full object-contain" />
        </a>}
        <div className="flex min-w-0 items-center gap-2 border-t border-slate-100 px-3 py-2 text-xs text-slate-600">
          <FileText className="size-4 shrink-0" />
          <span className="min-w-0 flex-1 truncate" title={file.name}>{file.name}</span>
          <a href={url} download={file.name} aria-label={`下载 ${file.name}`} className="rounded p-1 hover:bg-slate-100 focus-visible:outline-2 focus-visible:outline-offset-2"><Download className="size-4" /></a>
        </div>
      </div>;
    })}
  </div>;
}

function stopReasoning(steps: ProcessStep[] | undefined): ProcessStep[] {
  const result = [...(steps || [])];
  const last = result[result.length - 1];
  if (last?.kind === "reasoning" && last.streaming) result[result.length - 1] = { ...last, streaming: false };
  return result;
}

function projectRunEvents(events: RunEventRecord[], messageId: string): ChatMessage {
  const steps: ProcessStep[] = [];
  let content = "";
  let pendingText = "";
  let pendingReasoning = "";
  let reasoningStartedAt: number | undefined;
  let reasoningCompletedAt: number | undefined;
  let turn = 0;
  let reasoningSequence = 0;
  let pendingApprovalCall: { id: string; name: string; arguments: unknown } | null = null;

  const settleReasoning = (complete = true) => {
    if (!pendingReasoning) return;
    reasoningSequence += 1;
    steps.push({
      id: `restored-reasoning-${reasoningSequence}`,
      kind: "reasoning",
      label: "推理内容",
      description: pendingReasoning,
      startedAt: reasoningStartedAt,
      completedAt: reasoningCompletedAt,
      streaming: !complete,
    });
    pendingReasoning = "";
    reasoningStartedAt = undefined;
    reasoningCompletedAt = undefined;
  };
  const settleProgress = () => {
    settleReasoning();
    if (!pendingText) return;
    turn += 1;
    steps.push({
      id: `restored-progress-${turn}`,
      kind: "progress",
      label: "模型说明",
      description: pendingText,
    });
    pendingText = "";
  };

  for (const event of events) {
    if (event.type === "reasoning_delta") {
      pendingReasoning += event.payload || "";
      const time = timestamp(event.createdAt);
      reasoningStartedAt ??= time;
      reasoningCompletedAt = timestamp(event.endAt) ?? time ?? reasoningCompletedAt;
    } else if (event.type === "model_delta") {
      settleReasoning();
      pendingText += event.payload || "";
    } else if (event.type === "model_response") {
      settleReasoning();
    } else if (event.type === "tool_call") {
      settleProgress();
      const tool = parseToolEvent(event.payload || "");
      let argumentsValue: unknown = tool.details;
      try {
        argumentsValue = JSON.parse(tool.details);
      } catch {
      }
      steps.push({
        id: tool.id || `restored-tool-${event.id}`,
        kind: "tool",
        label: tool.name,
        arguments: argumentsValue,
        result: null,
        startedAt: timestamp(event.createdAt),
      });
    } else if (event.type === "tool_approval_required") {
      const tool = parseToolEvent(event.payload || "");
      let argumentsValue: unknown = tool.details;
      try {
        argumentsValue = JSON.parse(tool.details);
      } catch {
      }
      const pendingIndex = pendingToolIndex(steps, tool);
      const pendingStep = pendingIndex >= 0 ? steps[pendingIndex] : null;
      if (pendingIndex >= 0) steps.splice(pendingIndex, 1);
      pendingApprovalCall = {
        id: pendingStep?.id || tool.id || `approval-${event.id}`,
        name: tool.name,
        arguments: pendingStep?.arguments ?? argumentsValue,
      };
    } else if (event.type === "tool_result") {
      const tool = parseToolEvent(event.payload || "");
      const matching = steps[pendingToolIndex(steps, tool)];
      if (matching) {
        matching.result = tool.details;
        matching.completedAt = timestamp(event.createdAt);
      }
      pendingApprovalCall = null;
    } else if (event.type === "tool_approval_granted" && pendingApprovalCall) {
      steps.push({
        id: pendingApprovalCall.id,
        kind: "tool",
        label: pendingApprovalCall.name,
        arguments: pendingApprovalCall.arguments,
        result: null,
        startedAt: timestamp(event.createdAt),
      });
      pendingApprovalCall = null;
    } else if (event.type === "tool_approval_denied" && pendingApprovalCall) {
      steps.push({
        id: pendingApprovalCall.id,
        kind: "tool",
        label: pendingApprovalCall.name,
        arguments: pendingApprovalCall.arguments,
        result: "已拒绝",
        denied: true,
      });
      pendingApprovalCall = null;
    } else if (event.type === "run_completed") {
      settleReasoning();
      if (pendingText) content = pendingText;
      else if (!content && event.payload) content = event.payload;
      pendingText = "";
    }
  }
  settleReasoning(false);
  if (pendingText && !content) content = pendingText;

  return { id: messageId, role: "assistant", content, steps };
}

let messageSequence = 0;

function nextMessageId(prefix: string) {
  messageSequence += 1;
  return `${prefix}-${Date.now()}-${messageSequence}`;
}

function formatToolValue(value: unknown) {
  if (typeof value === "string") return value;
  return JSON.stringify(value ?? {});
}

function CopyMessageAction({ content, role }: { content: string; role: "user" | "assistant" }) {
  const [state, setState] = useState<"idle" | "copied" | "error">("idle");
  useEffect(() => {
    if (state === "idle") return;
    const timer = window.setTimeout(() => setState("idle"), 2000);
    return () => window.clearTimeout(timer);
  }, [state]);
  const label = state === "copied" ? "已复制" : state === "error" ? "复制失败" : role === "user" ? "复制消息" : "复制回答";
  return (
    <MessageAction tooltip={label} label={label} onClick={() => {
      if (!navigator.clipboard) { setState("error"); return; }
      void navigator.clipboard.writeText(content).then(() => setState("copied"), () => setState("error"));
    }}>
      {state === "copied" ? <Check /> : <Copy />}
    </MessageAction>
  );
}

export function ApprovalCard({ toolName, argumentsValue, onRespond }: {
  toolName: string;
  argumentsValue: unknown;
  onRespond: (approved: boolean, scope?: "once" | "session" | "always") => void;
}) {
  return (
    <Item variant="outline" className="mb-4 mr-auto w-full gap-4 rounded-2xl">
      <div className="flex min-w-36 flex-1 items-start gap-4">
        <ItemMedia className="pt-0.5">
          <TerminalIcon className="size-4" />
        </ItemMedia>
        <ItemContent className="min-w-0">
          <ItemTitle className="block w-full break-words">
            运行 <code className="break-all">{toolName}</code> 吗？
          </ItemTitle>
          <ItemDescription className="line-clamp-none whitespace-pre-wrap break-all font-mono">
            {formatToolValue(argumentsValue)}
          </ItemDescription>
        </ItemContent>
      </div>
      <ItemActions className="ml-auto flex shrink-0 flex-wrap gap-1.5">
        <Button size="sm" variant="outline" className="rounded-full shadow-none" onClick={() => onRespond(false)}>
          拒绝
        </Button>
        <Button size="sm" variant="outline" className="rounded-full shadow-none" onClick={() => onRespond(true, "session")}>
          本会话允许
        </Button>
        <Button size="sm" className="rounded-full bg-foreground text-background hover:bg-foreground/90" onClick={() => onRespond(true, "once")}>
          仅本次允许
        </Button>
      </ItemActions>
    </Item>
  );
}

function ToolCallCard({ step, active = false, now }: { step: ProcessStep; active?: boolean; now?: number }) {
  const status = step.denied ? "已拒绝" : active ? "正在调用" : step.result == null ? "等待结果" : "已调用";
  const end = step.completedAt ?? (active ? now : undefined);
  const elapsed = step.startedAt != null && end != null && end >= step.startedAt
    ? formatElapsed(end - step.startedAt) : null;

  return (
    <Item variant="outline" className="my-2 mr-auto w-full items-start gap-4 rounded-2xl">
      <ItemMedia>
        <TerminalIcon className="size-4" />
      </ItemMedia>
      <ItemContent className="min-w-0">
        <ItemTitle className="block w-full break-words">
          {status} <code className="break-all">{step.label}</code>
        </ItemTitle>
        {elapsed ? <span className="text-xs text-muted-foreground">执行耗时 {elapsed}</span> : null}
        <ItemDescription className="line-clamp-none whitespace-pre-wrap break-all font-mono">
          {formatToolValue(step.arguments)}
        </ItemDescription>
        {step.result != null && !step.denied ? (
          <details className="text-sm text-muted-foreground">
            <summary className="cursor-pointer select-none">查看结果</summary>
            <pre className="mt-2 max-h-60 overflow-auto whitespace-pre-wrap break-all font-mono text-xs">{formatToolValue(step.result)}</pre>
          </details>
        ) : null}
      </ItemContent>
    </Item>
  );
}

function ProcessBlock({ message, loading }: { message: ChatMessage; loading: boolean }) {
  const [open, setOpen] = useState(loading);
  const [now, setNow] = useState(() => Date.now());
  const steps = message.steps || [];
  const hasContent = steps.length > 0;

  useEffect(() => {
    if (!loading) setOpen(false);
  }, [loading]);

  useEffect(() => {
    if (!loading || !message.startedAt) return;
    setNow(Date.now());
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [loading, message.startedAt]);

  const elapsed =
    message.startedAt == null
      ? null
      : formatElapsed((message.completedAt ?? now) - message.startedAt);

  return (
    <ChainOfThought open={open} onOpenChange={setOpen}>
      <ChainOfThoughtHeader>
        <span className="flex w-full items-center justify-between gap-3">
          <span>{loading ? "正在处理" : hasContent ? "执行过程" : "处理过程"}</span>
          {elapsed ? <span className="font-mono text-xs tabular-nums">总耗时 {elapsed}</span> : null}
        </span>
      </ChainOfThoughtHeader>
      <ChainOfThoughtContent>
        {loading && !hasContent ? (
          <ChainOfThoughtStep label="连接模型并生成回答" status="active" />
        ) : null}
        {steps.map((step, index) => {
          const active =
            loading &&
            index === steps.length - 1 &&
            (step.kind === "reasoning" ? step.streaming !== false : step.kind !== "tool" || step.result == null);
          if (step.kind !== "tool") {
            const reasoningEnd = active ? now : step.completedAt;
            const reasoningTime = step.kind === "reasoning" && step.startedAt != null && reasoningEnd != null
              ? ` · 推理输出耗时 ${formatElapsed(reasoningEnd - step.startedAt)}` : "";
            return (
              <ChainOfThoughtStep
                key={step.id}
                label={(step.kind === "reasoning"
                  ? active ? "正在推理" : "推理完成"
                  : step.label) + reasoningTime}
                status={active ? "active" : "complete"}
                defaultOpen={active}
              >
                <span className="block whitespace-pre-wrap">{step.description || ""}</span>
              </ChainOfThoughtStep>
            );
          }
          return <ToolCallCard key={step.id} step={step} active={active} now={now} />;
        })}
      </ChainOfThoughtContent>
    </ChainOfThought>
  );
}


function ReplayProcessBlock({ message }: { message: ChatMessage }) {
  const [timedSteps, setTimedSteps] = useState<ProcessStep[] | null>(null);
  const attemptedTiming = useRef(false);
  const steps = timedSteps ?? message.steps ?? [];
  const elapsed = message.startedAt != null && message.completedAt != null && message.completedAt >= message.startedAt
    ? formatElapsed(message.completedAt - message.startedAt) : null;
  if (steps.length === 0 && !elapsed) return null;
  return (
    <ChainOfThought defaultOpen={false} onOpenChange={(open) => {
      if (!open || !message.runId || attemptedTiming.current || !steps.some((step) => (step.kind === "tool" || step.kind === "reasoning") && step.startedAt == null)) return;
      attemptedTiming.current = true;
      void api.runEvents(message.runId).then((events) => {
        const recorded = projectRunEvents(events, message.id).steps || [];
        setTimedSteps(matchReasoningTimings(matchToolTimings(message.steps || [], recorded), recorded));
      }).catch(() => { attemptedTiming.current = false; });
    }}>
      <ChainOfThoughtHeader>
        <span className="flex w-full items-center justify-between gap-3">
          <span>执行过程</span>
          {elapsed ? <span className="font-mono text-xs tabular-nums">总耗时 {elapsed}</span> : null}
        </span>
      </ChainOfThoughtHeader>
      <ChainOfThoughtContent>
        {steps.map((step) =>
          step.kind !== "tool" ? (
            <ChainOfThoughtStep
              key={step.id}
              label={step.kind === "reasoning"
                ? `已完成推理${step.startedAt != null && step.completedAt != null ? ` · 推理输出耗时 ${formatElapsed(step.completedAt - step.startedAt)}` : ""}`
                : step.label}
              status="complete"
            >
              <span className="block whitespace-pre-wrap">{step.description || ""}</span>
            </ChainOfThoughtStep>
          ) : (
            <ToolCallCard key={step.id} step={step} />
          ),
        )}
      </ChainOfThoughtContent>
    </ChainOfThought>
  );
}

function AnswerVersions({ conversationId, eventId, revision, disabled, onSelect }: {
  conversationId: string; eventId: string; revision: string; disabled: boolean; onSelect: (id: string) => void;
}) {
  const [versions, setVersions] = useState<Array<{ conversationId: string; questionEventId: string }>>([]);
  useEffect(() => {
    let cancelled = false;
    void api.retryVersions(conversationId, eventId).then((items) => {
      if (!cancelled) setVersions(items);
    }).catch(() => { if (!cancelled) setVersions([]); });
    return () => { cancelled = true; };
  }, [conversationId, eventId, revision]);
  const index = versions.findIndex((version) => version.conversationId === conversationId && version.questionEventId === eventId);
  if (versions.length < 2 || index < 0) return null;
  return <span className="inline-flex items-center gap-1 text-xs text-muted-foreground" aria-label="回答版本">
    <button type="button" aria-label="上一个回答版本" disabled={disabled || index === 0} onClick={() => onSelect(versions[index - 1].conversationId)}>‹</button>
    <span>{index + 1} / {versions.length}</span>
    <button type="button" aria-label="下一个回答版本" disabled={disabled || index === versions.length - 1} onClick={() => onSelect(versions[index + 1].conversationId)}>›</button>
  </span>;
}

export default function ChatView() {
  const [draft, setDraft] = useState("");
  const [apiKey] = useState("");
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [conversationId, setConversationId] = useState<string | null>(null);
  const [status, setStatus] = useState<ChatStatus>("ready");
  const [error, setError] = useState("");
  const [messageActionNotice, setMessageActionNotice] = useState("");
  const [compactStatus, setCompactStatus] = useState("");
  const [compacting, setCompacting] = useState(false);
  const [contextRevision, setContextRevision] = useState(0);
  const [contextState, setContextState] = useState<{
    key: string; data: ConversationContext | null; loading: boolean; error: boolean;
  } | null>(null);
  const [approval, setApproval] = useState<{
    runId: string;
    messageId: string;
    toolName: string;
    arguments?: any;
  } | null>(null);
  const [models, setModels] = useState<ModelSummary[]>([]);
  const [agents, setAgents] = useState<AgentSummary[]>([]);
  const [tools, setTools] = useState<ToolSummary[]>([]);
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [modelId, setModelId] = useState("");
  const [agentId, setAgentId] = useState("");
  const [modeOverride, setModeOverride] = useState<AgentMode | null>(null);
  const mode = modeOverride ?? agentMode(agents.find((agent) => agent.id === agentId)?.mode);
  const [permissionMode, setPermissionMode] = useState("REQUEST_APPROVAL");
  const [reasoningEfforts, setReasoningEfforts] = useState<Record<string, string>>({});
  const reasoningEffort = reasoningEfforts[modelId || "default"] || "default";
  const [attachments, setAttachments] = useState<AttachmentSummary[]>([]);
  const [todos, setTodos] = useState<ConversationTodo[]>([]);
  const [todoError, setTodoError] = useState(false);
  const todoScope = useRef<string | null>(null);
  const todoRequest = useRef(0);
  const [uploading, setUploading] = useState(false);
  const composerInputRef = useRef<HTMLTextAreaElement>(null);
  const pendingTurnText = useRef<PendingTurnText | null>(null);
  const lastRunId = useRef<string | null>(null);
  const eventCursor = useRef(0);
  const activeRunSubscription = useRef<AbortController | null>(null);
  const activeRunId = useRef<string | null>(null);
  const localStreamActive = useRef(false);
  const lastAssistantMessageId = useRef<string | null>(null);
  const conversationGeneration = useRef(0);
  const activeStream = useRef<AbortController | null>(null);
  const replayedConversationId = useRef<string | null>(null);
  const [searchParams, setSearchParams] = useSearchParams();
  const selectedConversationId = searchParams.get("conversationId");
  const contextKey = JSON.stringify([conversationId, modelId]);
  const currentContext = contextState?.key === contextKey ? contextState : null;

  useEffect(() => {
    if (!conversationId || status === "submitted" || status === "streaming") return;
    let cancelled = false;
    setContextState((previous) => ({
      key: contextKey, data: previous?.key === contextKey ? previous.data : null, loading: true, error: false,
    }));
    void api.conversationContext(conversationId, modelId).then((data) => {
      if (!cancelled) setContextState({ key: contextKey, data, loading: false, error: false });
    }).catch(() => {
      if (!cancelled) setContextState({ key: contextKey, data: null, loading: false, error: true });
    });
    return () => { cancelled = true; };
  }, [conversationId, modelId, contextKey, status, contextRevision]);

  const refreshTodos = useCallback(async (id: string) => {
    if (todoScope.current !== id) return;
    const request = ++todoRequest.current;
    try {
      const items = await api.conversationTodos(id);
      if (todoScope.current === id && request === todoRequest.current) {
        setTodos(items);
        setTodoError(false);
      }
    } catch {
      if (todoScope.current === id && request === todoRequest.current) setTodoError(true);
    }
  }, []);

  useEffect(() => {
    todoScope.current = conversationId;
    todoRequest.current += 1;
    setTodos([]);
    setTodoError(false);
    if (conversationId) void refreshTodos(conversationId);
    return () => {
      todoScope.current = null;
      todoRequest.current += 1;
    };
  }, [conversationId, refreshTodos]);

  useEffect(() => {
    if (!conversationId || (status !== "submitted" && status !== "streaming")) return;
    const timer = window.setInterval(() => void refreshTodos(conversationId), 2000);
    return () => window.clearInterval(timer);
  }, [conversationId, status, refreshTodos]);

  useEffect(() => {
    api.models().then((items) => {
      setModels(items);
      const active = items.find((item) => item.active && item.enabled !== false) || items[0];
      if (active) setModelId((current) => current || active.id);
    }).catch(() => {});
    api.agents().then((items) => {
      setAgents(items);
      if (items[0]) setAgentId((current) => current || items[0].id);
    }).catch(() => {});
    api.tools().then(setTools).catch(() => {});
    api.skills().then(setSkills).catch(() => {});
  }, []);

  async function recoverActiveRun(conversationId: string, signal: AbortSignal, knownRuns?: RunSummary[], requestedRunId?: string) {
    if (localStreamActive.current) return;
    const runs = knownRuns ?? await api.runs(conversationId);
    const latest = runs
      .filter((run) => run.conversationId === conversationId)
      .filter((run) => requestedRunId ? run.id === requestedRunId : !["COMPLETED", "FAILED", "CANCELLED"].includes(run.status))
      .sort((a, b) => String(b.startedAt || "").localeCompare(String(a.startedAt || "")))[0];
    if (!latest || signal.aborted) return false;
    activeRunId.current = latest.id;

    let events = await api.runEvents(latest.id);
    if (events.length === 0) {
      const snapshot = await api.runSnapshot(latest.id).catch(() => null);
      if (snapshot) {
        const recovered: RunEventRecord[] = [];
        let syntheticId = Math.max(1, snapshot.version - 1);
        if (snapshot.reasoning) {
          recovered.push({
            id: syntheticId++, runId: latest.id, type: "reasoning_delta",
            payload: snapshot.reasoning, createdAt: snapshot.updatedAt || latest.startedAt,
          } as RunEventRecord);
        }
        if (snapshot.text) {
          recovered.push({
            id: syntheticId++, runId: latest.id, type: "model_delta",
            payload: snapshot.text, createdAt: snapshot.updatedAt || latest.startedAt,
          } as RunEventRecord);
        }
        if (snapshot.status === "completed") {
          recovered.push({
            id: snapshot.version, runId: latest.id, type: "run_completed",
            payload: snapshot.text, createdAt: snapshot.updatedAt || latest.startedAt,
          } as RunEventRecord);
        }
        events = recovered;
      }
    }
    eventCursor.current = events.reduce((max, event) => Math.max(max, event.id), 0);
    const messageId = `run-${latest.id}`;
    let currentStatus = latest.status;

    const renderRun = () => {
      const projection = projectRunEvents(events, messageId);
      const terminal = events.some((event) =>
        event.type === "run_completed" || event.type === "run_failed" || event.type === "run_cancelled");
      const waiting = currentStatus === "WAITING_APPROVAL" && !terminal;
      const lastStop = [...events].reverse().find((event) =>
        terminal ? ["run_completed", "run_failed", "run_cancelled"].includes(event.type)
          : waiting && event.type === "tool_approval_required");
      const rendered: ChatMessage = {
        ...projection,
        startedAt: timestamp(latest.startedAt),
        running: !terminal && !waiting,
        completedAt: timestamp(lastStop?.createdAt),
      };
      setMessages((items) => {
        let lastUserIndex = -1;
        for (let index = items.length - 1; index >= 0; index -= 1) {
          if (items[index].role === "user") {
            lastUserIndex = index;
            break;
          }
        }
        const prefix = lastUserIndex >= 0 ? items.slice(0, lastUserIndex + 1) : items;
        return [...prefix, rendered];
      });
      lastAssistantMessageId.current = messageId;
    };
    renderRun();

    const terminalEvent = events.findLast((event) => ["run_completed", "run_failed", "run_cancelled"].includes(event.type));
    if (terminalEvent || ["COMPLETED", "FAILED", "CANCELLED"].includes(latest.status)) {
      if (terminalEvent?.type === "run_failed" || latest.status === "FAILED") {
        const message = terminalEvent?.payload || latest.error || "流式请求失败";
        setMessages((items) => [...items, { id: `run-error-${latest.id}`, role: "assistant", content: message, error: true }]);
        setStatus("error");
      } else setStatus("ready");
      window.dispatchEvent(new Event("aster:conversation-updated"));
      return true;
    }

    if (latest.status === "WAITING_APPROVAL") {
      const pending = await api.pendingApproval(latest.id);
      setApproval({
        runId: latest.id,
        messageId: lastAssistantMessageId.current || nextMessageId("assistant"),
        toolName: pending.toolName,
        arguments: pending.arguments,
      });
      setMessages((items) => items.map((message) =>
        message.running ? { ...message, running: false, completedAt: Date.now() } : message,
      ));
      setStatus("ready");
    } else {
      setStatus("streaming");
    }

    void api.subscribeRunEvents(latest.id, () => eventCursor.current, (envelope) => {
      if (envelope.id <= eventCursor.current) return;
      eventCursor.current = envelope.id;
      const type = envelope.event.type;
      events = [...events, envelope.event];
      if (type === "tool_result" && /^todo_(add|start|done|list)$/.test(parseToolEvent(envelope.event.payload || "").name)) {
        void refreshTodos(conversationId);
      }
      if (type === "tool_approval_required") {
        currentStatus = "WAITING_APPROVAL";
        void api.pendingApproval(latest.id).then((pending) => {
          if (signal.aborted) return;
          setApproval({ runId: latest.id, messageId, toolName: pending.toolName, arguments: pending.arguments });
          setStatus("ready");
        }).catch(() => {});
      }
      if (type === "tool_approval_granted" || type === "tool_approval_denied" || type === "run_resumed") currentStatus = "RUNNING";
      renderRun();
      if (type === "tool_approval_granted" || type === "run_resumed") setStatus("streaming");
      if (type === "run_completed" || type === "run_cancelled") setStatus("ready");
      if (type === "run_failed") {
        setStatus("error");
        const message = envelope.event.payload || "流式请求失败";
        setError(message);
        setMessages((items) => [...items, { id: `run-error-${latest.id}`, role: "assistant", content: message, error: true }]);
      }
    }, signal, (snapshot) => {
      if (signal.aborted) return;
      events = snapshot.events;
      eventCursor.current = snapshot.version;
      currentStatus = snapshot.status;
      renderRun();
      if (snapshot.status === "FAILED") {
        const terminal = [...events].reverse().find((event) => event.type === "run_failed");
        const message = terminal?.payload || latest.error || "流式请求失败";
        setMessages((items) => [...items, { id: `run-error-${latest.id}`, role: "assistant", content: message, error: true }]);
        setStatus("error");
      } else if (snapshot.status === "COMPLETED" || snapshot.status === "CANCELLED") setStatus("ready");
      else if (snapshot.status === "WAITING_APPROVAL") {
        void api.pendingApproval(latest.id).then((pending) => {
          if (!signal.aborted) setApproval({ runId: latest.id, messageId, toolName: pending.toolName, arguments: pending.arguments });
        }).catch(() => {});
        setStatus("ready");
      } else setStatus("streaming");
    }).catch((error) => {
      if (signal.aborted) return;
      if (error instanceof HttpResponseError && error.status === 410) {
        void recoverActiveRun(conversationId, signal, undefined, latest.id);
        return;
      }
      setStatus("error");
      setError(error instanceof Error ? error.message : "恢复运行进度失败");
    });
    return true;
  }

  async function recoverInterruptedRun(id: string, runId: string, generation: number) {
    localStreamActive.current = false;
    const controller = new AbortController();
    activeRunSubscription.current?.abort();
    activeRunSubscription.current = controller;
    setError("");
    setStatus("streaming");
    let missingRunAttempts = 0;
    let connectionAttempts = 0;
    while (true) {
      if (controller.signal.aborted || generation !== conversationGeneration.current) return true;
      try {
        const run = await api.run(runId);
        if (await recoverActiveRun(id, controller.signal, [run], runId)) return true;
      } catch (error) {
        if (error instanceof HttpResponseError && error.status === 404 && ++missingRunAttempts >= 20) return false;
        if (error instanceof HttpResponseError && error.status >= 400 && error.status < 500 && error.status !== 404) return false;
        // The server may still be creating the run when the initial connection drops.
      }
      await new Promise((resolve) => window.setTimeout(resolve, Math.min(500 * ++connectionAttempts, 5000)));
    }
  }

  useEffect(() => {
    const selectedId = selectedConversationId;
    // The URL is updated when a new conversation starts; it is still the same
    // local stream and must not be aborted as if the user changed conversations.
    if (selectedId && replayedConversationId.current === selectedId) return;
    setMessageActionNotice("");
    conversationGeneration.current += 1;
    activeStream.current?.abort();
    activeStream.current = null;
    activeRunSubscription.current?.abort();
    activeRunId.current = null;
    eventCursor.current = 0;
    if (!selectedId) {
      replayedConversationId.current = null;
      setConversationId(null);
      setMessages([]);
      setApproval(null);
      setAttachments([]);
      setError("");
      setStatus("ready");
      return;
    }
    let cancelled = false;
    const recoveryController = new AbortController();
    activeRunSubscription.current = recoveryController;
    setStatus("submitted");
    setConversationId(selectedId);
    setError("");

    api.conversationMessages(selectedId)
      .then(async (items) => {
        if (cancelled) return;
        const replayed: ChatMessage[] = [];
        let currentAssistant: ChatMessage | null = null;
        let toolSteps = new Map<string, ProcessStep>();

        function flushAssistant() {
          if (!currentAssistant) return;
          const meaningful = Boolean(currentAssistant.content) || (currentAssistant.steps || []).length > 0;
          if (meaningful) replayed.push(currentAssistant);
          currentAssistant = null;
          toolSteps = new Map<string, ProcessStep>();
        }

        function assistantMessage() {
          if (!currentAssistant) {
            currentAssistant = {
              id: `${selectedId}-assistant-${replayed.length}`,
              role: "assistant",
              content: "",
              steps: [],
              runId: [...replayed].reverse().find((message) => message.role === "user")?.runId,
            };
          }
          return currentAssistant;
        }

        for (const item of items || []) {
          const role = String(item.role || "").toLowerCase();
          if (role === "tool") {
            const assistant = assistantMessage();
            const id = item.toolCallId || `tool-result-${replayed.length}-${assistant.steps?.length || 0}`;
            const existing = toolSteps.get(id);
            if (existing) {
              existing.result = item.content;
            } else {
              const fallback: ProcessStep = {
                id,
                kind: "tool",
                label: (item.toolCalls || [])[0]?.name || item.toolCallId || "tool",
                result: item.content,
                arguments: (item.toolCalls || [])[0]?.arguments,
              };
              toolSteps.set(id, fallback);
              assistant.steps = [...(assistant.steps || []), fallback];
            }
            continue;
          }
          if (role === "user") {
            flushAssistant();
            replayed.push({
              id: `${selectedId}-user-${replayed.length}`,
              role: "user",
              content: item.content || "",
              eventId: item.eventId || undefined,
              runId: item.runId || undefined,
              attachments: item.attachments || [],
            });
            continue;
          }
          if (role === "assistant" && (item.content || item.reasoningContent || item.toolCalls?.length)) {
            const assistant = assistantMessage();
            const stepIndex = assistant.steps?.length || 0;
            if (item.reasoningContent) {
              assistant.steps = [
                ...(assistant.steps || []),
                {
                  id: `reasoning-${replayed.length}-${stepIndex}`,
                  kind: "reasoning",
                  label: "推理内容",
                  description: item.reasoningContent,
                },
              ];
            }
            const calls = item.toolCalls || [];
            const content = item.content === "null" ? "" : item.content || "";
            if (calls.length > 0) {
              if (content) {
                assistant.steps = [
                  ...(assistant.steps || []),
                  {
                    id: `progress-${replayed.length}-${stepIndex}`,
                    kind: "progress",
                    label: "模型说明",
                    description: content,
                  },
                ];
              }
              for (const call of calls) {
                const step: ProcessStep = {
                  id: call.id,
                  kind: "tool",
                  label: call.name || "tool",
                  arguments: call.arguments,
                  result: null,
                };
                toolSteps.set(call.id, step);
                assistant.steps = [...(assistant.steps || []), step];
              }
            } else if (content) {
              assistant.content = content;
            }
          }
        }
        flushAssistant();
        const runs = await api.runs(selectedId).catch(() => []);
        if (cancelled) return;
        const restored = restoreRunErrors(replayed, runs);
        const failed = restored.filter((message) => message.error && message.id.startsWith("run-error-"));
        const recovered = new Map<string, ChatMessage>();
        await Promise.all(failed.map(async (message) => {
          const runId = message.id.slice("run-error-".length);
          const events = await api.runEvents(runId).catch(() => []);
          if (!events.length) return;
          const projection = projectRunEvents(events, `run-${runId}`);
          if (projection.content || projection.steps?.length) recovered.set(message.id, projection);
        }));
        if (cancelled) return;
        const withPartials: ChatMessage[] = [];
        for (const message of restored) {
          const partial = recovered.get(message.id);
          if (partial) {
            let userIndex = withPartials.length - 1;
            while (userIndex >= 0 && withPartials[userIndex].role !== "user") userIndex -= 1;
            // The run projection includes the process messages already shown for this turn.
            if (userIndex >= 0) withPartials.splice(userIndex + 1);
            withPartials.push(partial);
          }
          withPartials.push(message);
        }
        setMessages(matchRunTimings(withPartials, runs));
        lastAssistantMessageId.current = [...replayed].reverse()
          .find((message) => message.role === "assistant")?.id || null;
        replayedConversationId.current = selectedId;
        setStatus("ready");
        void recoverActiveRun(selectedId, recoveryController.signal, runs);
      })
      .catch((requestError) => {
        if (!cancelled) {
          setError(
            requestError instanceof Error ? requestError.message : String(requestError),
          );
          setStatus("ready");
        }
      });

    return () => {
      cancelled = true;
      recoveryController.abort();
    };
  }, [selectedConversationId]);

  async function compactContext() {
    if (compacting || status === "submitted" || status === "streaming" || approval) {
      setError("请等待当前运行和工具调用结束后再压缩上下文。");
      return;
    }
    if (!conversationId) { setError("请先开始一个会话。"); return; }
    if (!window.confirm("压缩将调用当前模型，可能产生费用。原始消息会保留。继续吗？")) return;
    setCompacting(true);
    setError("");
    setCompactStatus("正在压缩上下文…");
    try {
      const result = await api.compactConversation(conversationId, modelId);
      setCompactStatus(result.compacted
        ? `上下文已压缩，估算 ${result.beforeEstimatedTokens} → ${result.estimatedTokens} / ${result.maxTokens} tokens。`
        : "没有可压缩的新消息。");
    } catch (requestError) {
      setCompactStatus("");
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    } finally {
      setCompacting(false);
      setContextRevision((revision) => revision + 1);
    }
  }

  function prepareMessage(source: ChatMessage) {
    if (status === "submitted" || status === "streaming" || compacting || approval) return;
    const prepared = prepareMessageDraft(source.content, draft, source.attachments?.length || 0, attachments.length);
    if (prepared.requiresConfirmation && !window.confirm("输入框已有草稿，替换为这条消息的文本吗？")) return;
    setDraft(source.content);
    setMessageActionNotice(prepared.notice);
    requestAnimationFrame(() => composerInputRef.current?.focus());
  }

  async function send(text: string, retrySource?: ChatMessage) {
    if (!retrySource && text.trim() === "/compact") { await compactContext(); return; }
    if (compacting) return;
    const selectedAttachments = retrySource ? [...(retrySource.attachments || [])] : [...attachments];
    const value = text.trim() || (selectedAttachments.length ? "请查看这些附件。" : "");
    if (!value || uploading || status === "submitted" || status === "streaming" || (retrySource && (!conversationId || !retrySource.eventId))) return;
    const selectedModel = models.find((item) => item.id === modelId);
    if (selectedAttachments.some((file) => file.contentType?.startsWith("image/")) && selectedModel?.supportsVision === false) {
      setError("当前模型未启用视觉能力，请选择支持图片的模型。");
      return;
    }
    let targetConversationId = conversationId;
    if (!targetConversationId) {
      targetConversationId = crypto.randomUUID();
      setConversationId(targetConversationId);
      replayedConversationId.current = targetConversationId;
      setSearchParams({ conversationId: targetConversationId }, { replace: true });
    }
    localStreamActive.current = true;
    const streamGeneration = conversationGeneration.current;
    const requestId = crypto.randomUUID();
    activeRunId.current = requestId;
    lastRunId.current = null;
    const streamController = new AbortController();
    activeStream.current = streamController;
    setStatus("submitted");
    setError("");
    setMessageActionNotice("");
    if (!retrySource) setDraft("");
    const assistantMessageId = nextMessageId("assistant");
    const userMessageId = retrySource?.id || nextMessageId("user");
    let retryAccepted = false;
    setMessages((items) => [
      ...(retrySource ? items.slice(0, items.findIndex((item) => item.id === retrySource.id) + 1) : [
        ...items, { id: userMessageId, role: "user" as const, content: value, attachments: selectedAttachments },
      ]),
      {
        id: assistantMessageId,
        role: "assistant",
        content: "",
        steps: [],
        startedAt: Date.now(),
        running: true,
        requestMode: mode,
      },
    ]);

    const patch = (updater: (message: ChatMessage) => ChatMessage) => {
      setMessages((items) => {
        const next = [...items];
        const index = next.length - 1;
        next[index] = updater(next[index]);
        return next;
      });
    };
    pendingTurnText.current = {
      messageId: assistantMessageId,
      text: "",
      reasoningId: null,
      hadToolCall: false,
    };
    const patchPendingTurnText = (updater: (turn: PendingTurnText) => PendingTurnText) => {
      const current = pendingTurnText.current;
      if (!current || current.messageId !== assistantMessageId) return;
      pendingTurnText.current = updater(current);
    };
    const settlePendingTurnText = (turn: PendingTurnText, asProcess: boolean) => {
      if (!turn.text) return;
      patch((message) => {
        if (!asProcess) return { ...message, content: turn.text };
        return {
          ...message,
          content: "",
          steps: [
            ...(message.steps || []),
            {
              id: `progress-${turn.messageId}-${Date.now()}`,
              kind: "progress",
              label: "模型说明",
              description: turn.text,
            },
          ],
        };
      });
    };

    try {
      const options = {
          apiKey: apiKey || undefined,
          conversationId: targetConversationId || undefined,
          requestId,
          modelId: modelId || undefined,
          agentId: agentId || undefined,
          mode,
          attachmentIds: selectedAttachments.map((file) => file.fileId),
          permissionMode,
          reasoningEffort: reasoningEffort === "default" ? undefined : reasoningEffort,
        };
      const onStreamEvent = (event: string, data: any) => {
          if (conversationGeneration.current !== streamGeneration) return;
          if (event === "ready") {
            if (retrySource && data?.conversationId) {
              retryAccepted = true;
              targetConversationId = data.conversationId;
              setConversationId(data.conversationId);
              replayedConversationId.current = data.conversationId;
              setSearchParams({ conversationId: data.conversationId }, { replace: true });
              window.dispatchEvent(new Event("aster:conversation-updated"));
              if (attachments.length) setMessageActionNotice("草稿附件已保留，但属于原会话；在新分支发送前请移除并重新上传。");
            } else {
              const sent = new Set(selectedAttachments.map((file) => file.fileId));
              setAttachments((items) => items.filter((file) => !sent.has(file.fileId)));
            }
            if (data?.questionEventId) setMessages((items) => items.map((item) =>
              item.id === userMessageId ? { ...item, eventId: data.questionEventId, runId: data.runId || item.runId } : item));
            if (data?.runId) activeRunId.current = data.runId;
            return;
          }
          if (event === "reasoning_delta") {
            patchPendingTurnText((turn) => ({ ...turn, reasoningId: null }));
            patch((message) => {
              const delta = String(data);
              const current = message.steps || [];
              const last = current[current.length - 1];
              if (last && last.kind === "reasoning" && last.streaming !== false) {
                return {
                  ...message,
                  steps: [
                    ...current.slice(0, -1),
                    { ...last, description: (last.description || "") + delta, completedAt: Date.now() },
                  ],
                };
              }
              return {
                ...message,
                steps: [
                  ...current,
                  {
                    id: `reasoning-${current.length}-${Date.now()}`,
                    kind: "reasoning",
                    label: "推理内容",
                    description: delta,
                    startedAt: Date.now(),
                    completedAt: Date.now(),
                    streaming: true,
                  },
                ],
              };
            });
            return;
          }
          if (event === "delta") {
            patch((message) => ({ ...message, steps: stopReasoning(message.steps) }));
            patchPendingTurnText((turn) => ({ ...turn, text: turn.text + String(data) }));
            const streamedText = pendingTurnText.current?.text || "";
            patch((message) => ({ ...message, content: streamedText }));
            setStatus("streaming");
            return;
          }
          if (event === "tool_call") {
            const pending = pendingTurnText.current;
            if (pending) {
              pending.hadToolCall = true;
              settlePendingTurnText(pending, true);
              pendingTurnText.current = { ...pending, text: "", reasoningId: null, hadToolCall: true };
            }
            patch((message) => ({
              ...message,
              steps: [
                ...(message.steps || []),
                {
                  id: String(data?.id || data?.name || Date.now()),
                  kind: "tool",
                  label: data?.name || "tool",
                  arguments: data?.arguments,
                  result: null,
                  startedAt: Date.now(),
                },
              ],
            }));
            return;
          }
          if (event === "tool_result") {
            patch((message) => ({ ...message, steps: completeToolStep(message.steps, data) }));
            if (/^todo_(add|start|done|list)$/.test(data?.name || "") && targetConversationId) {
              void refreshTodos(targetConversationId);
            }
            return;
          }
          if (event === "done") {
            const pending = pendingTurnText.current;
            if (pending) {
              if (!pending.hadToolCall && !data?.pendingApproval) {
                settlePendingTurnText(pending, false);
              } else if (pending.text) {
                settlePendingTurnText(pending, true);
              }
              pendingTurnText.current = null;
            }
            if (data?.pendingApproval) {
              patch((message) => ({
                ...message,
                steps: (() => {
                  const steps = [...(message.steps || [])];
                  const index = steps.findLastIndex((step) =>
                    step.kind === "tool"
                    && step.label === data.pendingApproval.toolName
                    && step.result == null);
                  if (index >= 0) steps.splice(index, 1);
                  return steps;
                })(),
                completedAt: Date.now(),
                running: false,
              }));
              setApproval({
                runId: data.runId,
                messageId: assistantMessageId,
                toolName: data.pendingApproval.toolName,
                arguments: data.pendingApproval.arguments,
              });
              lastRunId.current = data.runId || lastRunId.current;
              activeRunId.current = data.runId || activeRunId.current;
              setStatus("ready");
              return;
            }
            patch((message) => ({
              ...message,
              content: data?.answer || message.content,
              completedAt: Date.now(),
              running: false,
            }));
            const completedConversationId = data?.conversationId || targetConversationId;
            setConversationId(completedConversationId);
            if (completedConversationId) {
              // The completed message already has its live timing and steps. Do not replace it
              // with history when the URL gains this conversation id.
              replayedConversationId.current = completedConversationId;
              setSearchParams({ conversationId: completedConversationId }, { replace: true });
              window.dispatchEvent(new Event("aster:conversation-updated"));
            }
            lastRunId.current = data?.runId || lastRunId.current;
            activeRunId.current = data.runId || activeRunId.current;
            setStatus("ready");
            return;
          }
          if (event === "error") {
            throw new Error(typeof data === "string" ? data : data?.error || data?.message || "流式请求失败");
          }
        };
      if (retrySource && conversationId && retrySource.eventId) {
        await api.retryStream(conversationId, retrySource.eventId, options, onStreamEvent, streamController.signal);
      } else {
        await api.chatStream(value, options, onStreamEvent, streamController.signal);
      }
      if (conversationGeneration.current !== streamGeneration) return;
      setMessages((items) => {
        const next = [...items];
        for (let index = next.length - 1; index >= 0; index -= 1) {
          if (next[index].role === "assistant" && next[index].running) {
            next[index] = {
              ...next[index],
              completedAt: next[index].completedAt ?? Date.now(),
              running: false,
            };
            break;
          }
        }
        return next;
      });
      setStatus("ready");
    } catch (requestError) {
      if (conversationGeneration.current !== streamGeneration) return;
      if (requestError instanceof StreamInterruptedError && targetConversationId && (!retrySource || retryAccepted)
          && await recoverInterruptedRun(targetConversationId, requestId, streamGeneration)) return;
      if (retrySource && !retryAccepted) {
        setMessages(messages);
        pendingTurnText.current = null;
        setError(requestError instanceof StreamInterruptedError
          ? "重试连接中断，服务器可能已经开始执行；请检查会话列表后再操作。"
          : requestError instanceof Error ? requestError.message : String(requestError));
        setStatus("error");
        return;
      }
      const message =
        requestError instanceof Error ? requestError.message : String(requestError);
      setError(message);
      setMessages((items) => {
        const next = [...items];
        for (let index = next.length - 1; index >= 0; index -= 1) {
          if (next[index].role === "assistant" && next[index].running) {
            next[index] = {
              ...next[index],
              completedAt: next[index].completedAt ?? Date.now(),
              running: false,
            };
            break;
          }
        }
        return next;
      });
      setMessages((items) => [
        ...items,
        { id: nextMessageId("error"), role: "assistant", content: message, error: true },
      ]);
      setStatus("error");
    } finally {
      if (conversationGeneration.current === streamGeneration) localStreamActive.current = false;
    }
  }

  async function respondApproval(approved: boolean, scope: "once" | "session" | "always" = "once") {
    if (!approval) return;
    const currentApproval = approval;
    const streamGeneration = conversationGeneration.current;
    const patchMessage = (updater: (message: ChatMessage) => ChatMessage) => {
      setMessages((items) => items.map((message) =>
        message.id === currentApproval.messageId ? updater(message) : message,
      ));
    };
    let reasoningStepId: string | null = null;
    pendingTurnText.current = {
      messageId: currentApproval.messageId,
      text: "",
      reasoningId: null,
      hadToolCall: false,
    };
    const patchPendingTurnText = (updater: (turn: PendingTurnText) => PendingTurnText) => {
      const current = pendingTurnText.current;
      if (!current || current.messageId !== currentApproval.messageId) return;
      pendingTurnText.current = updater(current);
    };
    const settlePendingTurnText = (turn: PendingTurnText, asProcess: boolean) => {
      if (!turn.text) return;
      patchMessage((message) => {
        if (!asProcess) return { ...message, content: turn.text };
        return {
          ...message,
          steps: [
            ...(message.steps || []),
            {
              id: `progress-${turn.messageId}-${Date.now()}`,
              kind: "progress",
              label: "模型说明",
              description: turn.text,
            },
          ],
        };
      });
    };
    setStatus("submitted");
    localStreamActive.current = true;
    const streamController = new AbortController();
    activeStream.current = streamController;
    setError("");
    setApproval(null);
    patchMessage((message) => ({
      ...message,
      steps: [
        ...(message.steps || []),
        {
          id: `approval-${currentApproval.runId}`,
          kind: "tool",
          label: currentApproval.toolName,
          arguments: currentApproval.arguments,
          result: approved ? null : "已拒绝",
          denied: !approved,
          startedAt: approved ? Date.now() : undefined,
        },
      ],
      running: true,
      completedAt: undefined,
    }));
    try {
      await api.approveRunStream(
        currentApproval.runId,
        approved,
        apiKey || undefined,
        (event, data) => {
          if (conversationGeneration.current !== streamGeneration) return;
          if (event === "reasoning_delta") {
            patchPendingTurnText((turn) => ({ ...turn, reasoningId: null }));
            const delta = String(data);
            patchMessage((message) => {
              const current = message.steps || [];
              if (reasoningStepId) {
                return {
                  ...message,
                  steps: current.map((step) =>
                    step.id === reasoningStepId
                      ? { ...step, description: (step.description || "") + delta, completedAt: Date.now() }
                      : step,
                  ),
                };
              }
              const id = `reasoning-${current.length}-${Date.now()}`;
              reasoningStepId = id;
              return {
                ...message,
                steps: [
                  ...current,
                  { id, kind: "reasoning", label: "推理内容", description: delta, startedAt: Date.now(), completedAt: Date.now(), streaming: true },
                ],
              };
            });
            return;
          }
          if (event === "delta") {
            const delta = String(data);
            patchMessage((message) => ({ ...message, steps: stopReasoning(message.steps) }));
            patchPendingTurnText((turn) => ({ ...turn, text: turn.text + delta }));
            reasoningStepId = null;
            setStatus("streaming");
            return;
          }
          if (event === "tool_call") {
            const pending = pendingTurnText.current;
            if (pending) {
              pending.hadToolCall = true;
              settlePendingTurnText(pending, true);
              pendingTurnText.current = { ...pending, text: "", reasoningId: null, hadToolCall: true };
            }
            reasoningStepId = null;
            patchMessage((message) => ({
              ...message,
              steps: [
                ...(message.steps || []),
                {
                  id: String(data?.id || data?.name || Date.now()),
                  kind: "tool",
                  label: data?.name || "tool",
                  arguments: data?.arguments,
                  result: null,
                  startedAt: Date.now(),
                },
              ],
            }));
            return;
          }
          if (event === "tool_result") {
            patchMessage((message) => ({ ...message, steps: completeToolStep(message.steps, data) }));
            if (/^todo_(add|start|done|list)$/.test(data?.name || "") && conversationId) {
              void refreshTodos(conversationId);
            }
            return;
          }
          if (event === "approval_required") {
            setApproval({
              runId: currentApproval.runId,
              messageId: currentApproval.messageId,
              toolName: data?.toolName || "tool",
              arguments: data?.arguments,
            });
            return;
          }
          if (event === "done") {
            const pending = pendingTurnText.current;
            if (pending) {
              if (!pending.hadToolCall && !data?.pendingApproval) {
                settlePendingTurnText(pending, false);
              } else if (pending.text) {
                settlePendingTurnText(pending, true);
              }
              pendingTurnText.current = null;
            }
            patchMessage((message) => ({
              ...message,
              steps: data?.pendingApproval
                ? (() => {
                    const steps = [...(message.steps || [])];
                    const index = steps.findLastIndex((step) =>
                      step.kind === "tool"
                      && step.label === (data.pendingApproval.toolName || "tool")
                      && step.result == null);
                    if (index >= 0) steps.splice(index, 1);
                    return steps;
                  })()
                : message.steps,
              content: data?.answer || message.content,
              completedAt: Date.now(),
              running: false,
            }));
            if (data?.pendingApproval) {
              setApproval({
                runId: data.runId || currentApproval.runId,
                messageId: currentApproval.messageId,
                toolName: data.pendingApproval.toolName || "tool",
                arguments: data.pendingApproval.arguments,
              });
            } else {
              setApproval(null);
              window.dispatchEvent(new Event("aster:conversation-updated"));
            }
            setStatus("ready");
            return;
          }
          if (event === "error") {
            throw new Error(typeof data === "string" ? data : data?.error || data?.message || "审批恢复失败");
          }
        },
        streamController.signal,
        scope,
      );
      if (conversationGeneration.current !== streamGeneration) return;
      setStatus("ready");
    } catch (requestError) {
      if (conversationGeneration.current !== streamGeneration) return;
      if (requestError instanceof StreamInterruptedError && conversationId
          && await recoverInterruptedRun(conversationId, currentApproval.runId, streamGeneration)) return;
      const message = requestError instanceof Error ? requestError.message : String(requestError);
      setError(message);
      patchMessage((item) => ({
        ...item,
        completedAt: item.completedAt ?? Date.now(),
        running: false,
      }));
      setStatus("error");
    } finally {
      if (conversationGeneration.current === streamGeneration) localStreamActive.current = false;
    }
  }

  async function uploadFiles(files: File[]) {
    if (!files.length || uploading) return;
    if (attachments.length + files.length > 8) { setError("每条消息最多可添加 8 个附件。"); return; }
    const generation = conversationGeneration.current;
    setUploading(true);
    setError("");
    try {
      let targetId = conversationId;
      if (!targetId) {
        targetId = crypto.randomUUID();
        setConversationId(targetId);
        replayedConversationId.current = targetId;
        setSearchParams({ conversationId: targetId }, { replace: true });
      }
      for (const file of files) {
        const uploaded = await api.uploadAttachment(targetId, file);
        if (generation !== conversationGeneration.current) return;
        setAttachments((items) => [...items, uploaded]);
      }
      window.dispatchEvent(new Event("aster:conversation-updated"));
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    } finally {
      setUploading(false);
    }
  }

  async function stopCurrentRun() {
    activeStream.current?.abort();
    activeStream.current = null;
    activeRunSubscription.current?.abort();
    const runId = activeRunId.current || lastRunId.current;
    if (runId) {
      try {
        await api.cancelRun(runId);
      } catch {
        // The stream may already have completed between the click and the cancellation request.
      }
    }
    localStreamActive.current = false;
    setStatus("ready");
    setMessages((items) => items.map((message) =>
      message.running ? { ...message, running: false, completedAt: Date.now() } : message,
    ));
  }

  const lastUserIndex = messages.findLastIndex((message) => message.role === "user");
  let previousUserMessage: ChatMessage | undefined;
  const showingCurrentTodos = Boolean(conversationId && conversationId === selectedConversationId);
  const todoChecklist = <TodoChecklist items={showingCurrentTodos ? todos : []} error={showingCurrentTodos && todoError} onRetry={() => {
    if (conversationId) void refreshTodos(conversationId);
  }} />;

  return (
    <div className="relative flex size-full flex-col divide-y overflow-hidden">
      <Conversation>
        <ConversationContent className="mx-auto w-full max-w-3xl">
          {messages.length === 0 ? (
            <div className="flex min-h-64 flex-1 flex-col items-center justify-center gap-4 py-16 text-center">
              <Sparkles className="size-10 text-muted-foreground/50" />
              <div>
                <div className="font-medium">Aster Studio</div>
                <p className="mt-1 text-sm text-muted-foreground">
                  从一句话开始，或输入 / 使用快捷指令
                </p>
              </div>
              <Suggestions className="justify-center">
                {["帮我分析当前项目", "帮我制定执行计划", "帮我检查一段代码"].map((suggestion) => (
                  <Suggestion key={suggestion} suggestion={suggestion} onClick={(text) => {
                    if (suggestion === "帮我制定执行计划") setModeOverride("planning");
                    setDraft(text);
                  }} />
                ))}
              </Suggestions>
            </div>
          ) : (
            messages.map((item, index) => {
              const isLoading = item.role === "assistant" && Boolean(item.running);
              const priorUserMessage = previousUserMessage;
              if (item.role === "user") previousUserMessage = item;
              const canPrepare = status !== "submitted" && status !== "streaming" && !compacting && !approval;
              return (
                <Fragment key={item.id}>
                <Message from={item.role}>
                  <div className="w-full space-y-2">
                    {item.role === "assistant" ? (
                      isLoading ? (
                        <ProcessBlock message={item} loading={isLoading} />
                      ) : (
                        <ReplayProcessBlock message={item} />
                      )
                    ) : null}
                    {item.role === "assistant" && item.steps?.length ? <RecordedFileTree steps={item.steps} /> : null}
                    {item.content ? (
                      <MessageContent className={item.error ? "text-destructive" : undefined}>
                        <MessageResponse
                          mode={isLoading ? "streaming" : "static"}
                          isAnimating={isLoading}
                        >
                          {item.content}
                        </MessageResponse>
                      </MessageContent>
                    ) : null}
                    {item.role === "assistant" && <ArtifactList files={publishedArtifacts(item.steps)} />}
                    {item.role === "user" && item.attachments?.length ? <div className="ml-auto flex max-w-full flex-wrap justify-end gap-2">
                      {item.attachments.map((file) => <a key={file.fileId} href={`/api/v1/attachments/${encodeURIComponent(file.fileId)}`}
                        target="_blank" rel="noreferrer" title={file.name} className="overflow-hidden rounded-lg border bg-background text-sm hover:bg-muted">
                        {file.contentType?.startsWith("image/") ? <img src={`/api/v1/attachments/${encodeURIComponent(file.fileId)}`} alt={file.name} className="max-h-44 max-w-56 object-contain" /> : <span className="block max-w-56 truncate px-3 py-2">📄 {file.name}</span>}
                      </a>)}
                    </div> : null}
                    {item.role === "user" && item.content ? <MessageActions>
                      <CopyMessageAction content={item.content} role="user" />
                      <MessageAction tooltip="编辑后作为新消息" label="编辑后作为新消息" disabled={!canPrepare}
                        onClick={() => prepareMessage(item)}><Pencil /></MessageAction>
                    </MessageActions> : null}
                    {item.role === "assistant" && !isLoading && (item.content || priorUserMessage) ? <MessageActions>
                      {item.content ? <CopyMessageAction content={item.content} role="assistant" /> : null}
                      {priorUserMessage?.eventId ? <MessageAction tooltip="重新生成回答" label="重新生成回答"
                        disabled={!canPrepare} onClick={() => void send(priorUserMessage.content, priorUserMessage)}><RefreshCcw /></MessageAction> : null}
                      {conversationId && priorUserMessage?.eventId ? <AnswerVersions conversationId={conversationId}
                        eventId={priorUserMessage.eventId} revision={status} disabled={!canPrepare}
                        onSelect={(id) => { if (canPrepare) setSearchParams({ conversationId: id }); }} /> : null}
                    </MessageActions> : null}
                    {item.role === "assistant" && item.requestMode === "planning" && item.content && !item.error
                      && index === messages.length - 1 && status === "ready" && !approval && mode === "planning" ? (
                        <div><Button type="button" size="sm" variant="outline" onClick={() => {
                          setModeOverride("execution");
                          setDraft((current) => current.trim() ? current : "请按照上面的计划开始执行。");
                        }}>切换到 Build</Button></div>
                      ) : null}
                  </div>
                </Message>
                {index === lastUserIndex ? todoChecklist : null}
                </Fragment>
              );
            })
          )}
          {lastUserIndex < 0 ? todoChecklist : null}
          {approval ? (
            <ApprovalCard toolName={approval.toolName} argumentsValue={approval.arguments} onRespond={respondApproval} />
          ) : null}
        </ConversationContent>
        <ConversationScrollButton />
      </Conversation>

      <ChatComposer
        value={draft}
        inputRef={composerInputRef}
        onChange={(value) => { setDraft(value); setMessageActionNotice(""); }}
        onSubmit={() => void send(draft)}
        onStop={() => void stopCurrentRun()}
        onCompact={() => void compactContext()}
        context={currentContext?.data ?? null}
        hasConversation={Boolean(conversationId)}
        contextLoading={currentContext?.loading ?? false}
        contextError={currentContext?.error ?? false}
        canCompact={Boolean(conversationId) && !compacting && status !== "submitted" && status !== "streaming" && !approval}
        onRefreshContext={() => setContextRevision((revision) => revision + 1)}
        status={status}
        models={models}
        modelId={modelId}
        onModelChange={setModelId}
        agents={agents}
        agentId={agentId}
        onAgentChange={setAgentId}
        mode={mode}
        onModeChange={setModeOverride}
        tools={tools}
        skills={skills}
        permissionMode={permissionMode}
        onPermissionModeChange={setPermissionMode}
        reasoningEffort={reasoningEffort}
        onReasoningEffortChange={(effort) => setReasoningEfforts((current) => ({ ...current, [modelId || "default"]: effort }))}
        attachments={attachments}
        uploading={uploading}
        onUpload={(files) => { setMessageActionNotice(""); void uploadFiles(files); }}
        onRemoveAttachment={(fileId) => { setMessageActionNotice(""); setAttachments((items) => items.filter((item) => item.fileId !== fileId)); }}
      />
      {messageActionNotice ? <div role="status" className="mx-auto pb-2 text-center text-xs text-muted-foreground">{messageActionNotice}</div> : null}
      {compactStatus ? <div role="status" className="mx-auto pb-2 text-center text-xs text-muted-foreground">{compactStatus}</div> : null}
      {error ? (
        <div className="pointer-events-none absolute bottom-1 left-1/2 z-10 -translate-x-1/2 text-xs text-red-600">
          {error}
        </div>
      ) : null}
    </div>
  );
}
