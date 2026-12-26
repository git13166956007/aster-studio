import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { GitFork, Minimize2, Pencil, Search, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { ResourceGrid } from "@/components/ResourceGrid";
import { api, type ConversationSummary } from "@/utils/api";

export default function ConversationsView() {
  const navigate = useNavigate();
  const [items, setItems] = useState<ConversationSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [query, setQuery] = useState("");
  const [message, setMessage] = useState("");

  const load = useCallback(async () => {
    try {
      setItems(await api.conversations());
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function remove(id: string) {
    await api.deleteConversation(id);
    setItems((current) => current.filter((item) => item.id !== id));
    window.dispatchEvent(new Event("aster:conversation-updated"));
  }

  async function rename(item: ConversationSummary) {
    const next = window.prompt("输入新的会话标题：", item.title || "");
    if (!next || !next.trim() || next.trim() === item.title) return;
    await api.renameConversation(item.id, next.trim());
    setMessage("会话已重命名");
    await load();
    window.dispatchEvent(new Event("aster:conversation-updated"));
  }

  async function fork(item: ConversationSummary) {
    const res = await api.forkConversation(item.id, `${item.title || "新会话"}（分支）`);
    setMessage("已分叉创建新会话");
    await load();
    navigate(`/?conversationId=${encodeURIComponent(res.conversationId)}`);
  }

  async function compact(item: ConversationSummary) {
    const res = await api.compactConversation(item.id, "");
    setMessage(res.compacted
      ? `上下文已压缩：${res.beforeEstimatedTokens} → ${res.estimatedTokens} tokens`
      : "当前上下文无需压缩");
  }

  async function changeVisibility(item: ConversationSummary, visibility: "PRIVATE" | "WORKSPACE" | "TENANT") {
    const updated = await api.updateConversationVisibility(item.id, visibility);
    setItems((current) => current.map((row) => row.id === item.id ? { ...row, visibility: updated.visibility } : row));
    setMessage(`已更新可见性为：${visibility === "PRIVATE" ? "仅自己" : visibility === "TENANT" ? "租户共享" : "工作区共享"}`);
    window.dispatchEvent(new Event("aster:conversation-updated"));
  }

  const q = query.trim().toLowerCase();
  const filtered = q
    ? items.filter((item) => `${item.title || ""} ${item.id}`.toLowerCase().includes(q))
    : items;

  return (
    <div className="h-full overflow-y-auto p-6">
      <PageHeader title="全部会话" />
      <div className="mb-4 flex flex-wrap items-center gap-2">
        <div className="relative min-w-48 max-w-md flex-1">
          <Search className="absolute left-3 top-2.5 size-4 text-muted-foreground" />
          <Input className="pl-9" placeholder="搜索会话标题或 ID" value={query} onChange={(e) => setQuery(e.target.value)} />
        </div>
        {message ? <span className="text-xs text-muted-foreground">{message}</span> : null}
      </div>
      {loading ? (
        <div className="py-12 text-center text-sm text-muted-foreground">加载中…</div>
      ) : filtered.length === 0 ? (
        <PageEmpty title="暂无匹配会话" description="开始一次对话或调整搜索关键词" />
      ) : (
        <ResourceGrid>
          {filtered.map((item) => (
            <div key={item.id} className="rounded-lg border bg-card p-4">
              <div className="flex items-start justify-between gap-3">
                <button
                  className="text-left font-medium text-primary hover:underline"
                  onClick={() => navigate(`/?conversationId=${encodeURIComponent(item.id)}`)}
                >
                  {item.title || "新会话"}
                </button>
                <Button variant="ghost" size="icon-sm" aria-label="删除会话" onClick={() => void remove(item.id)}>
                  <Trash2 className="size-4" />
                </Button>
              </div>
              <div className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
                <span>{item.messageCount} 条消息</span>
                <select
                  aria-label="会话可见性"
                  value={item.visibility || "WORKSPACE"}
                  onChange={(e) => void changeVisibility(item, e.target.value as "PRIVATE" | "WORKSPACE" | "TENANT")}
                  className="h-6 rounded border bg-background px-1.5 text-xs text-foreground"
                >
                  <option value="PRIVATE">仅自己</option>
                  <option value="WORKSPACE">工作区共享</option>
                  <option value="TENANT">租户共享</option>
                </select>
              </div>
              <div className="mt-1 truncate font-mono text-xs text-muted-foreground">{item.id}</div>
              <div className="mt-3 flex flex-wrap gap-1.5">
                <Button size="sm" variant="outline" onClick={() => void rename(item)}>
                  <Pencil className="size-3.5" />重命名
                </Button>
                <Button size="sm" variant="outline" onClick={() => void fork(item)}>
                  <GitFork className="size-3.5" />分叉
                </Button>
                <Button size="sm" variant="outline" onClick={() => void compact(item)}>
                  <Minimize2 className="size-3.5" />压缩
                </Button>
              </div>
            </div>
          ))}
        </ResourceGrid>
      )}
    </div>
  );
}
