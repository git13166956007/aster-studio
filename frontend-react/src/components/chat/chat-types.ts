import type { AttachmentSummary, RunEventRecord } from "../../utils/api.ts";
import { timestamp } from "../../utils/run-timing.ts";
import { parseToolEvent, pendingToolIndex } from "../../utils/tool-events.ts";
import type { AgentMode } from "../../utils/agent-mode.ts";

export type ChatStatus = "ready" | "submitted" | "streaming" | "error";

export type ChatMessage = {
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

export type ProcessStep = {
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

export type PendingTurnText = {
  messageId: string;
  text: string;
  reasoningId: string | null;
  hadToolCall: boolean;
};

export function completeToolStep(steps: ProcessStep[] | undefined, data: { name?: string; result?: string | null }): ProcessStep[] {
  const result = [...(steps || [])];
  const index = result.findLastIndex((step) => step.kind === "tool" && step.result == null
    && (data?.name == null || step.label === data.name));
  if (index >= 0) result[index] = { ...result[index], result: data?.result ?? "", completedAt: Date.now() };
  return result;
}

export function publishedArtifacts(steps: ProcessStep[] | undefined): AttachmentSummary[] {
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

export function stopReasoning(steps: ProcessStep[] | undefined): ProcessStep[] {
  const result = [...(steps || [])];
  const last = result[result.length - 1];
  if (last?.kind === "reasoning" && last.streaming) result[result.length - 1] = { ...last, streaming: false };
  return result;
}

export function projectRunEvents(events: RunEventRecord[], messageId: string): ChatMessage {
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

export function nextMessageId(prefix: string) {
  messageSequence += 1;
  return `${prefix}-${Date.now()}-${messageSequence}`;
}

export function formatToolValue(value: unknown) {
  if (typeof value === "string") return value;
  return JSON.stringify(value ?? {});
}

export type AskUserPrompt = {
  question: string;
  options: string[];
  multiSelect: boolean;
  recommended?: string;
};

export function pendingAskUser(steps: ProcessStep[] | undefined): AskUserPrompt | null {
  if (!steps?.length) return null;
  const last = [...steps].reverse().find((step) => step.kind === "tool" && step.label === "ask_user" && step.result);
  if (!last?.result) return null;
  try {
    const parsed = JSON.parse(last.result);
    if (
      parsed?.type === "ask_user"
      && typeof parsed.question === "string"
      && parsed.question.trim().length > 0
      && Array.isArray(parsed.options)
    ) {
      const options = parsed.options.filter((item: unknown): item is string => typeof item === "string" && item.trim().length > 0);
      if (options.length < 2) return null;
      return {
        question: parsed.question.trim(),
        options,
        multiSelect: Boolean(parsed.multiSelect),
        recommended: typeof parsed.recommended === "string" && parsed.recommended.trim() ? parsed.recommended.trim() : undefined,
      };
    }
  } catch {
    return null;
  }
  return null;
}
