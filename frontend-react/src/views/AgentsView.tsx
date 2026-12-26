import { useCallback, useEffect, useState } from "react";
import { Check, Plus, Trash2, Zap } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { ResourceGrid } from "@/components/ResourceGrid";
import {
  api,
  type AgentSummary,
  type ModelSummary,
  type SubAgentSummary,
  type ToolSummary,
} from "@/utils/api";

const emptyAgent = { name: "", mode: "chat", systemPrompt: "", maxTurns: 8, enabled: true, active: false };
const emptySub = {
  name: "",
  mode: "execution",
  modelId: "",
  systemPrompt: "",
  maxTurns: 6,
  enabled: true,
  capabilityTags: "",
  allowedToolNames: [] as string[],
};

export default function AgentsView() {
  const [items, setItems] = useState<AgentSummary[]>([]);
  const [subAgents, setSubAgents] = useState<SubAgentSummary[]>([]);
  const [models, setModels] = useState<ModelSummary[]>([]);
  const [tools, setTools] = useState<ToolSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [showAgentForm, setShowAgentForm] = useState(false);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [agentForm, setAgentForm] = useState(emptyAgent);
  const [showSubForm, setShowSubForm] = useState(false);
  const [editingSubId, setEditingSubId] = useState<string | null>(null);
  const [subForm, setSubForm] = useState(emptySub);

  const load = useCallback(async () => {
    setError("");
    try {
      const [a, s, m, t] = await Promise.all([
        api.agents(),
        api.subAgents(),
        api.models().catch(() => [] as ModelSummary[]),
        api.tools().catch(() => [] as ToolSummary[]),
      ]);
      setItems(a);
      setSubAgents(s);
      setModels(m);
      setTools(t);
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载智能体配置");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function saveAgent() {
    if (!agentForm.name.trim()) return;
    setError("");
    try {
      const body = {
        name: agentForm.name.trim(),
        mode: agentForm.mode,
        systemPrompt: agentForm.systemPrompt,
        maxTurns: Number(agentForm.maxTurns) || 8,
        enabled: agentForm.enabled,
        active: agentForm.active,
      };
      if (editingId) await api.updateAgent(editingId, body);
      else await api.createAgent(body);
      setShowAgentForm(false);
      setEditingId(null);
      setAgentForm(emptyAgent);
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "保存 Agent 失败");
    }
  }

  async function saveSubAgent() {
    if (!subForm.name.trim()) return;
    setError("");
    try {
      const body = {
        name: subForm.name.trim(),
        mode: subForm.mode,
        modelId: subForm.modelId || null,
        systemPrompt: subForm.systemPrompt,
        maxTurns: Number(subForm.maxTurns) || 6,
        enabled: subForm.enabled,
        capabilityTags: subForm.capabilityTags.split(",").map((t) => t.trim()).filter(Boolean),
        allowedToolNames: subForm.allowedToolNames,
      };
      if (editingSubId) await api.updateSubAgent(editingSubId, body);
      else await api.createSubAgent(body);
      setShowSubForm(false);
      setEditingSubId(null);
      setSubForm(emptySub);
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "保存子 Agent 失败");
    }
  }

  function toggleSubTool(toolName: string) {
    setSubForm((prev) => ({
      ...prev,
      allowedToolNames: prev.allowedToolNames.includes(toolName)
        ? prev.allowedToolNames.filter((name) => name !== toolName)
        : [...prev.allowedToolNames, toolName],
    }));
  }

  function modelName(id?: string | null) {
    if (!id) return "跟随当前激活模型";
    const found = models.find((m) => m.id === id);
    return found ? (found.name || found.model) : id;
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-6xl px-5 py-7 sm:px-8">
        <PageHeader
          title="智能体"
          actions={
            <div className="flex gap-2">
              <Button
                size="sm"
                variant="outline"
                onClick={() => {
                  setEditingSubId(null);
                  setSubForm(emptySub);
                  setShowSubForm(true);
                }}
              >
                <Plus className="size-4" />新建子 Agent
              </Button>
              <Button size="sm" onClick={() => { setEditingId(null); setAgentForm(emptyAgent); setShowAgentForm(true); }}>
                <Plus className="size-4" />新建 Agent
              </Button>
            </div>
          }
        />
        {error ? (
          <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>
        ) : null}

        {showAgentForm ? (
          <form
            className="mb-6 grid gap-4 rounded-lg border bg-card p-5 md:grid-cols-2"
            onSubmit={(e) => { e.preventDefault(); void saveAgent(); }}
          >
            <div className="font-medium md:col-span-2">{editingId ? "编辑 Agent" : "新建 Agent"}</div>
            <div className="space-y-1">
              <Label>名称</Label>
              <Input value={agentForm.name} onChange={(e) => setAgentForm({ ...agentForm, name: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label>模式</Label>
              <select
                className="h-9 w-full rounded-md border bg-background px-3 text-sm"
                value={agentForm.mode}
                onChange={(e) => setAgentForm({ ...agentForm, mode: e.target.value })}
              >
                <option value="chat">chat（问答）</option>
                <option value="planning">planning（规划）</option>
                <option value="execution">execution（执行）</option>
              </select>
            </div>
            <div className="space-y-1">
              <Label>最大轮次</Label>
              <Input type="number" min={1} max={64} value={agentForm.maxTurns} onChange={(e) => setAgentForm({ ...agentForm, maxTurns: Number(e.target.value) })} />
            </div>
            <div className="flex items-end gap-4 text-sm">
              <label className="flex items-center gap-2">
                <input type="checkbox" checked={agentForm.enabled} onChange={(e) => setAgentForm({ ...agentForm, enabled: e.target.checked })} />启用
              </label>
              <label className="flex items-center gap-2">
                <input type="checkbox" checked={agentForm.active} onChange={(e) => setAgentForm({ ...agentForm, active: e.target.checked })} />设为当前
              </label>
            </div>
            <div className="space-y-1 md:col-span-2">
              <Label>系统提示词</Label>
              <Textarea rows={4} value={agentForm.systemPrompt} onChange={(e) => setAgentForm({ ...agentForm, systemPrompt: e.target.value })} />
            </div>
            <div className="flex gap-2 md:col-span-2">
              <Button type="submit" size="sm"><Check className="size-4" />保存</Button>
              <Button type="button" size="sm" variant="outline" onClick={() => setShowAgentForm(false)}>取消</Button>
            </div>
          </form>
        ) : null}

        {loading ? (
          <div className="py-12 text-center text-sm text-muted-foreground">加载中…</div>
        ) : items.length === 0 ? (
          <PageEmpty title="暂无 Agent" description="点击右上角创建 Agent 配置" />
        ) : (
          <ResourceGrid>
            {items.map((item) => (
              <div key={item.id} className="rounded-lg border bg-card p-4">
                <div className="flex items-center justify-between gap-2">
                  <div className="font-medium">{item.name}</div>
                  <div className="flex gap-1">
                    {item.active ? <Badge>当前</Badge> : null}
                    {item.mode ? <Badge variant="secondary">{item.mode}</Badge> : null}
                  </div>
                </div>
                <p className="mt-1 line-clamp-3 text-sm text-muted-foreground">{item.systemPrompt || "无系统提示词"}</p>
                <div className="mt-3 flex flex-wrap gap-2">
                  {!item.active ? (
                    <Button size="sm" variant="outline" onClick={() => void api.activateAgent(item.id).then(load)}>
                      <Zap className="size-3.5" />激活
                    </Button>
                  ) : null}
                  <Button
                    size="sm"
                    variant="outline"
                    onClick={() => {
                      setEditingId(item.id);
                      setAgentForm({
                        name: item.name,
                        mode: item.mode || "chat",
                        systemPrompt: item.systemPrompt || "",
                        maxTurns: item.maxTurns || 8,
                        enabled: item.enabled !== false,
                        active: Boolean(item.active),
                      });
                      setShowAgentForm(true);
                    }}
                  >
                    编辑
                  </Button>
                  <Button size="sm" variant="ghost" onClick={() => void api.deleteAgent(item.id).then(load)}>
                    <Trash2 className="size-3.5" />
                  </Button>
                </div>
              </div>
            ))}
          </ResourceGrid>
        )}

        <section className="mt-10">
          <h2 className="mb-3 text-base font-semibold">子智能体（Sub-Agents）</h2>
          {showSubForm ? (
            <form
              className="mb-4 grid gap-4 rounded-lg border bg-card p-5 md:grid-cols-2"
              onSubmit={(e) => { e.preventDefault(); void saveSubAgent(); }}
            >
              <div className="font-medium md:col-span-2">{editingSubId ? "编辑子智能体" : "新建子智能体"}</div>
              <div className="space-y-1">
                <Label>名称</Label>
                <Input value={subForm.name} onChange={(e) => setSubForm({ ...subForm, name: e.target.value })} />
              </div>
              <div className="space-y-1">
                <Label>模式</Label>
                <select
                  className="h-9 w-full rounded-md border bg-background px-3 text-sm"
                  value={subForm.mode}
                  onChange={(e) => setSubForm({ ...subForm, mode: e.target.value })}
                >
                  <option value="execution">execution（执行）</option>
                  <option value="planning">planning（规划）</option>
                  <option value="chat">chat（问答）</option>
                </select>
              </div>
              <div className="space-y-1">
                <Label>绑定模型</Label>
                <select
                  className="h-9 w-full rounded-md border bg-background px-3 text-sm"
                  value={subForm.modelId}
                  onChange={(e) => setSubForm({ ...subForm, modelId: e.target.value })}
                >
                  <option value="">默认（跟随当前激活模型）</option>
                  {models.map((model) => (
                    <option key={model.id} value={model.id}>
                      {model.name || model.model} ({model.provider})
                    </option>
                  ))}
                </select>
              </div>
              <div className="space-y-1">
                <Label>最大轮次</Label>
                <Input
                  type="number"
                  min={1}
                  max={64}
                  value={subForm.maxTurns}
                  onChange={(e) => setSubForm({ ...subForm, maxTurns: Number(e.target.value) })}
                />
              </div>
              <div className="space-y-1">
                <Label>能力标签（逗号分隔）</Label>
                <Input placeholder="例如 code,review" value={subForm.capabilityTags} onChange={(e) => setSubForm({ ...subForm, capabilityTags: e.target.value })} />
              </div>
              <div className="flex items-end gap-4 text-sm">
                <label className="flex items-center gap-2">
                  <input
                    type="checkbox"
                    checked={subForm.enabled}
                    onChange={(e) => setSubForm({ ...subForm, enabled: e.target.checked })}
                  />
                  启用
                </label>
              </div>
              <div className="space-y-1.5 md:col-span-2">
                <Label>允许工具（不选表示不额外限制）</Label>
                <div className="flex max-h-36 flex-wrap gap-1.5 overflow-y-auto rounded-md border bg-background p-2">
                  {tools.length === 0 ? (
                    <span className="text-xs text-muted-foreground">暂无可选工具</span>
                  ) : tools.map((tool) => {
                    const checked = subForm.allowedToolNames.includes(tool.name);
                    return (
                      <button
                        key={tool.name}
                        type="button"
                        onClick={() => toggleSubTool(tool.name)}
                        className={`rounded-full border px-2.5 py-1 text-xs transition-colors ${
                          checked
                            ? "border-foreground bg-foreground text-background"
                            : "border-border bg-muted/40 text-muted-foreground hover:text-foreground"
                        }`}
                      >
                        {tool.name}
                      </button>
                    );
                  })}
                </div>
              </div>
              <div className="space-y-1 md:col-span-2">
                <Label>系统提示词</Label>
                <Textarea rows={3} value={subForm.systemPrompt} onChange={(e) => setSubForm({ ...subForm, systemPrompt: e.target.value })} />
              </div>
              <div className="flex gap-2 md:col-span-2">
                <Button type="submit" size="sm"><Check className="size-4" />{editingSubId ? "保存" : "创建"}</Button>
                <Button type="button" size="sm" variant="outline" onClick={() => { setShowSubForm(false); setEditingSubId(null); }}>取消</Button>
              </div>
            </form>
          ) : null}
          {subAgents.length === 0 ? (
            <p className="text-sm text-muted-foreground">暂无子 Agent 配置。</p>
          ) : (
            <ResourceGrid>
              {subAgents.map((sub) => (
                <div key={sub.id} className="rounded-lg border bg-card p-4">
                  <div className="flex items-center justify-between gap-2">
                    <div className="font-medium">{sub.name}</div>
                    <div className="flex gap-1">
                      {sub.enabled === false ? <Badge variant="outline">已禁用</Badge> : null}
                      <Badge variant="secondary">{sub.mode || "execution"}</Badge>
                    </div>
                  </div>
                  <p className="mt-1 line-clamp-2 text-xs text-muted-foreground">{sub.systemPrompt || "无系统提示词"}</p>
                  <div className="mt-2 space-y-1 text-[11px] text-muted-foreground">
                    <div>模型：{modelName(sub.modelId)}</div>
                    <div>
                      工具：{sub.allowedToolNames?.length ? sub.allowedToolNames.join(", ") : "不限"}
                      {sub.maxTurns ? ` · 最大 ${sub.maxTurns} 轮` : ""}
                    </div>
                  </div>
                  {sub.capabilityTags?.length ? (
                    <div className="mt-2 flex flex-wrap gap-1">
                      {sub.capabilityTags.map((tag) => <Badge key={tag} variant="outline">{tag}</Badge>)}
                    </div>
                  ) : null}
                  <div className="mt-3 flex flex-wrap gap-2">
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => {
                        setEditingSubId(sub.id);
                        setSubForm({
                          name: sub.name,
                          mode: sub.mode?.toLowerCase() || "execution",
                          modelId: sub.modelId || "",
                          systemPrompt: sub.systemPrompt || "",
                          maxTurns: sub.maxTurns || 6,
                          enabled: sub.enabled !== false,
                          capabilityTags: (sub.capabilityTags || []).join(", "),
                          allowedToolNames: sub.allowedToolNames || [],
                        });
                        setShowSubForm(true);
                      }}
                    >
                      编辑
                    </Button>
                    <Button size="sm" variant="ghost" onClick={() => void api.deleteSubAgent(sub.id).then(load)}>
                      <Trash2 className="size-3.5" />删除
                    </Button>
                  </div>
                </div>
              ))}
            </ResourceGrid>
          )}
        </section>
      </div>
    </div>
  );
}
