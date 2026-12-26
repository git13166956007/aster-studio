import { useCallback, useEffect, useState } from "react";
import { Plus, RefreshCw, ShieldAlert, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { api, type HookRuleRecord } from "@/utils/api";

const emptyForm = {
  name: "",
  event: "PRE_TOOL_USE",
  toolPattern: "*",
  argumentPattern: "",
  action: "BLOCK",
  targetUrl: "",
  message: "",
  enabled: true,
};

export default function HooksView() {
  const [items, setItems] = useState<HookRuleRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [form, setForm] = useState(emptyForm);
  const [showForm, setShowForm] = useState(false);

  const load = useCallback(async () => {
    setError("");
    try {
      setItems(await api.hooks());
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载生命周期钩子");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function save() {
    if (!form.name.trim()) return;
    setError("");
    try {
      await api.createHook({
        ...form,
        name: form.name.trim(),
        toolPattern: form.toolPattern.trim() || "*",
        argumentPattern: form.argumentPattern.trim() || null,
        targetUrl: form.targetUrl.trim() || null,
        message: form.message.trim() || null,
      });
      setForm(emptyForm);
      setShowForm(false);
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建钩子失败");
    }
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-5xl px-5 py-7 sm:px-8">
        <PageHeader
          title="生命周期钩子"
          actions={
            <div className="flex gap-2">
              <Button size="sm" variant="outline" onClick={() => void load()}>
                <RefreshCw className="size-4" />刷新
              </Button>
              <Button size="sm" onClick={() => setShowForm((v) => !v)}>
                <Plus className="size-4" />新建规则
              </Button>
            </div>
          }
        />
        <p className="mb-4 text-sm text-muted-foreground">
          在工具调用前/后（PreToolUse / PostToolUse）、审批或任务停止时执行拦截、审计记录或 Webhook 通知。
        </p>
        {error ? (
          <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>
        ) : null}

        {showForm ? (
          <form
            className="mb-6 grid gap-4 rounded-lg border bg-card p-5 md:grid-cols-2"
            onSubmit={(e) => { e.preventDefault(); void save(); }}
          >
            <div className="space-y-1">
              <Label>规则名称</Label>
              <Input placeholder="例如：拦截 rm -rf" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label>触发时机</Label>
              <select className="h-9 w-full rounded-md border bg-background px-3 text-sm" value={form.event} onChange={(e) => setForm({ ...form, event: e.target.value })}>
                <option value="PRE_TOOL_USE">PRE_TOOL_USE（调用前）</option>
                <option value="POST_TOOL_USE">POST_TOOL_USE（调用后）</option>
                <option value="ON_APPROVAL">ON_APPROVAL（审批时）</option>
                <option value="ON_STOP">ON_STOP（结束前校验）</option>
                <option value="PRE_COMPACT">PRE_COMPACT（压缩前）</option>
                <option value="SESSION_START">SESSION_START（会话开始）</option>
              </select>
            </div>
            <div className="space-y-1">
              <Label>工具匹配模式（支持 * 通配）</Label>
              <Input placeholder="例如 workspace_* 或 shell_exec" value={form.toolPattern} onChange={(e) => setForm({ ...form, toolPattern: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label>参数匹配（子串或正则，可选）</Label>
              <Input placeholder="例如 rm -rf 或 drop table" value={form.argumentPattern} onChange={(e) => setForm({ ...form, argumentPattern: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label>执行动作</Label>
              <select className="h-9 w-full rounded-md border bg-background px-3 text-sm" value={form.action} onChange={(e) => setForm({ ...form, action: e.target.value })}>
                <option value="BLOCK">BLOCK（拦截执行）</option>
                <option value="AUDIT_LOG">AUDIT_LOG（记录审计）</option>
                <option value="WEBHOOK">WEBHOOK（异步推送）</option>
              </select>
            </div>
            <div className="space-y-1">
              <Label>提示消息 / 拦截原因</Label>
              <Input placeholder="例如：高危命令已被企业策略拦截" value={form.message} onChange={(e) => setForm({ ...form, message: e.target.value })} />
            </div>
            {form.action === "WEBHOOK" ? (
              <div className="space-y-1 md:col-span-2">
                <Label>Webhook URL（公网 HTTPS）</Label>
                <Input placeholder="https://..." value={form.targetUrl} onChange={(e) => setForm({ ...form, targetUrl: e.target.value })} />
              </div>
            ) : null}
            <div className="flex gap-2 md:col-span-2">
              <Button type="submit" size="sm">保存规则</Button>
              <Button type="button" size="sm" variant="outline" onClick={() => setShowForm(false)}>取消</Button>
            </div>
          </form>
        ) : null}

        {loading ? (
          <p className="py-12 text-center text-sm text-muted-foreground">加载中…</p>
        ) : items.length === 0 ? (
          <PageEmpty title="暂无钩子规则" description="点击右上角创建安全拦截、审计或 Webhook 规则。" />
        ) : (
          <div className="space-y-3">
            {items.map((item) => (
              <div key={item.id} className="flex flex-wrap items-center gap-3 rounded-lg border bg-card px-4 py-3">
                <ShieldAlert className="size-4 shrink-0 text-muted-foreground" />
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-medium">{item.name}</span>
                    <Badge variant="secondary">{item.event}</Badge>
                    <Badge variant={item.action === "BLOCK" ? "destructive" : "outline"}>{item.action}</Badge>
                  </div>
                  <div className="mt-1 text-xs text-muted-foreground">
                    工具：<code className="font-mono">{item.toolPattern}</code>
                    {item.argumentPattern ? <> · 参数：<code className="font-mono">{item.argumentPattern}</code></> : null}
                    {item.message ? <> · {item.message}</> : null}
                  </div>
                </div>
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => void api.updateHook(item.id, { enabled: !item.enabled }).then(load)}
                >
                  {item.enabled ? "禁用" : "启用"}
                </Button>
                <Button size="icon-sm" variant="ghost" onClick={() => void api.deleteHook(item.id).then(load)}>
                  <Trash2 className="size-4" />
                </Button>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
