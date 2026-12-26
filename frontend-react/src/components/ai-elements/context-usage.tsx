import { CircleGauge, RefreshCw } from "lucide-react";
import {
  DropdownMenu, DropdownMenuContent, DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import type { ConversationContext } from "@/utils/api";

type Props = {
  context: ConversationContext | null;
  hasConversation: boolean;
  loading: boolean;
  error: boolean;
  busy: boolean;
  canCompact: boolean;
  onRefresh: () => void;
  onCompact: () => void;
};

/** The server reports a history budget, not a complete model-request token count. */
export function ContextUsage({ context, hasConversation, loading, error, busy, canCompact, onRefresh, onCompact }: Props) {
  const percentage = context && context.maxTokens > 0
    ? Math.min(100, Math.max(0, (context.estimatedTokens / context.maxTokens) * 100)) : null;
  const label = percentage == null ? "上下文" : `上下文 ${Math.round(percentage)}%`;
  return <DropdownMenu>
    <DropdownMenuTrigger asChild>
      <button type="button" title={label} aria-label={`${label}，查看历史消息预算`}
        className="flex h-7 shrink-0 items-center gap-1 rounded-lg px-2 text-xs text-muted-foreground outline-none transition-colors hover:bg-muted/70 hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring">
        <CircleGauge className="size-3.5" aria-hidden="true" />
        {percentage != null ? <span className="tabular-nums">{Math.round(percentage)}%</span> : null}
      </button>
    </DropdownMenuTrigger>
    <DropdownMenuContent side="top" align="end" className="w-72 max-w-[calc(100vw-2rem)] rounded-xl p-4">
      <div className="flex items-center justify-between gap-2">
        <div className="text-sm font-medium">历史消息预算</div>
        {hasConversation && <button type="button" onClick={onRefresh} disabled={loading || busy}
          aria-label="刷新上下文估算" className="rounded p-1 text-muted-foreground hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50">
          <RefreshCw className={`size-3.5 ${loading ? "animate-spin" : ""}`} />
        </button>}
      </div>
      {!hasConversation ? <p className="mt-2 text-xs text-muted-foreground">开始会话后显示用量。</p>
        : error ? <p role="status" className="mt-2 text-xs text-destructive">无法读取上下文估算，请重试。</p>
        : !context ? <p role="status" className="mt-2 text-xs text-muted-foreground">{busy ? "运行结束后显示上下文估算。" : "正在读取上下文估算…"}</p>
        : <>
          <div className="mt-3 flex items-baseline justify-between gap-2 text-xs tabular-nums">
            <span className="font-medium text-foreground">约 {context.estimatedTokens.toLocaleString()} tokens</span>
            <span className="text-muted-foreground">/ {context.maxTokens.toLocaleString()}</span>
          </div>
          <div role="progressbar" aria-label="历史消息预算占用估算" aria-valuemin={0} aria-valuemax={100}
            aria-valuenow={Math.round(percentage ?? 0)} className="mt-2 h-1.5 overflow-hidden rounded-full bg-muted">
            <div className="h-full rounded-full bg-foreground" style={{ width: `${percentage ?? 0}%` }} />
          </div>
          <p className="mt-2 text-xs text-muted-foreground">{context.messageCount} 条纳入上下文的消息{busy ? " · 运行中显示上次估算" : ""}</p>
          {context.truncated && <p className="mt-1 text-xs text-amber-700">部分历史未直接纳入，可能已被摘要替代或截断。</p>}
        </>}
      <p className="mt-3 text-xs leading-relaxed text-muted-foreground">仅估算会话历史与摘要，不含系统提示、工具定义、记忆等；不是完整请求用量或费用。</p>
      <button type="button" onClick={onCompact} disabled={!canCompact}
        className="mt-3 w-full rounded-md border px-3 py-2 text-xs font-medium hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring disabled:cursor-not-allowed disabled:opacity-50">
        压缩上下文
      </button>
    </DropdownMenuContent>
  </DropdownMenu>;
}
