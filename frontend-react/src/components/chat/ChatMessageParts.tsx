import { useEffect, useRef, useState } from "react";
import { Check, Copy, Download, FileText, TerminalIcon, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Item,
  ItemActions,
  ItemContent,
  ItemDescription,
  ItemMedia,
  ItemTitle,
} from "@/components/ui/item";
import {
  MessageAction,
  MessageResponse,
} from "@/components/ai-elements/message";
import {
  ChainOfThought,
  ChainOfThoughtContent,
  ChainOfThoughtHeader,
  ChainOfThoughtStep,
} from "@/components/ai-elements/chain-of-thought";
import { api, type AttachmentSummary } from "@/utils/api";
import { formatElapsed, matchReasoningTimings, matchToolTimings } from "@/utils/run-timing";
import {
  formatToolValue,
  projectRunEvents,
  type ChatMessage,
  type ProcessStep,
} from "./chat-types";

export function ArtifactList({ files }: { files: AttachmentSummary[] }) {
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

export function CopyMessageAction({ content, role }: { content: string; role: "user" | "assistant" }) {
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

export function ToolCallCard({ step, active = false, now }: { step: ProcessStep; active?: boolean; now?: number }) {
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

export function ProcessBlock({ message, loading }: { message: ChatMessage; loading: boolean }) {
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

export function ReplayProcessBlock({ message }: { message: ChatMessage }) {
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

export function AnswerVersions({ conversationId, eventId, revision, disabled, onSelect }: {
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

export function ArtifactDrawer({ title, content, onClose }: {
  title: string;
  content: string;
  onClose: () => void;
}) {
  const [copied, setCopied] = useState(false);

  return (
    <aside className="flex w-[420px] max-w-[48vw] shrink-0 flex-col border-l bg-card">
      <div className="flex items-center justify-between gap-2 border-b px-4 py-3">
        <div className="min-w-0">
          <div className="text-[11px] font-medium uppercase tracking-wide text-muted-foreground">Artifact 预览</div>
          <div className="truncate text-sm font-medium">{title}</div>
        </div>
        <div className="flex shrink-0 items-center gap-1">
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            aria-label="复制内容"
            title="复制内容"
            onClick={() => {
              void navigator.clipboard.writeText(content).then(() => {
                setCopied(true);
                window.setTimeout(() => setCopied(false), 1800);
              });
            }}
          >
            {copied ? <Check className="size-4 text-emerald-600" /> : <Copy className="size-4" />}
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            aria-label="下载 Markdown"
            title="下载 Markdown"
            onClick={() => {
              const blob = new Blob([content], { type: "text/markdown;charset=utf-8" });
              const url = URL.createObjectURL(blob);
              const anchor = document.createElement("a");
              anchor.href = url;
              anchor.download = `${title.replace(/[^a-zA-Z0-9\u4e00-\u9fa5_-]+/g, "-").replace(/^-|-$/g, "") || "artifact"}.md`;
              document.body.appendChild(anchor);
              anchor.click();
              anchor.remove();
              URL.revokeObjectURL(url);
            }}
          >
            <Download className="size-4" />
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            aria-label="关闭预览"
            title="关闭预览"
            onClick={onClose}
          >
            <X className="size-4" />
          </Button>
        </div>
      </div>
      <div className="flex-1 overflow-y-auto px-5 py-4 text-sm">
        <MessageResponse>{content}</MessageResponse>
      </div>
    </aside>
  );
}
