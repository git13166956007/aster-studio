import { useEffect, useState } from "react";
import { Check, Plus, RefreshCw, Trash2, Upload } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { Badge } from "@/components/ui/badge";
import { api, type SkillSummary, type WorkspaceSummary } from "@/utils/api";
import { ConfirmDialog } from "@/components/ConfirmDialog";

const emptyForm = { id: "", name: "", version: "0.1.0", description: "", content: "", enabled: true };

const STARTER_TEMPLATES = [
  {
    id: "enterprise-code-review",
    name: "代码审查专家",
    version: "1.0.0",
    description: "按安全、并发、边界条件与可测试性审阅变更并给出分级建议。",
    content: "你是资深代码审查专家。审阅变更时请按以下顺序输出：\n1. 关键风险（P0/P1：安全漏洞、越权、并发竞态、数据丢失）\n2. 行为与边界问题\n3. 缺失的自动化测试\n4. 简洁可执行的修复建议（附代码位置）",
  },
  {
    id: "incident-triage",
    name: "线上故障排障",
    version: "1.0.0",
    description: "结构化分析日志、报错堆栈与指标，给出止血步骤和根因假设。",
    content: "你是 SRE 故障排查助手。收到告警或堆栈时请输出：\n1. 影响范围与现象摘要\n2. Top 3 根因假设及验证命令\n3. 优先止血方案与回滚风险\n4. 事后改进项（监控/测试/限流）",
  },
  {
    id: "prd-spec-review",
    name: "需求拆解与方案评审",
    version: "1.0.0",
    description: "将模糊需求拆解为验收标准、接口变更、风险点与排期阶段。",
    content: "你是企业架构与产品评审助手。请将需求整理为：\n1. 目标与非目标\n2. 关键流程与异常场景\n3. API / 数据表变更清单\n4. 安全/权限/兼容性风险\n5. 可验证的验收标准",
  },
  {
    id: "data-log-analysis",
    name: "数据与日志分析",
    version: "1.0.0",
    description: "分析 CSV/日志/指标数据，提炼异常波动、分布特征与业务结论。",
    content: "你是数据分析助手。分析日志或表格数据时请：\n1. 先说明数据范围与缺失项\n2. 给出关键统计与异常峰值\n3. 列出可能原因和进一步核查维度\n4. 禁止编造原始数据中不存在的数值",
  },
];

export default function SkillsView() {
  const [items, setItems] = useState<SkillSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [showForm, setShowForm] = useState(false);
  const [editing, setEditing] = useState(false);
  const [form, setForm] = useState(emptyForm);
  const [error, setError] = useState("");
  const [deleteTarget, setDeleteTarget] = useState<SkillSummary | null>(null);
  const [archive, setArchive] = useState<File | null>(null);
  const [archiveId, setArchiveId] = useState("");
  const [preview, setPreview] = useState<{ files: string[]; containsScripts: boolean; instructions: string } | null>(null);
  const [importing, setImporting] = useState(false);
  const [scope, setScope] = useState<"tenant" | "workspace">("tenant");
  const [workspace, setWorkspace] = useState<WorkspaceSummary | null>(null);
  const [goal, setGoal] = useState("");
  const [drafting, setDrafting] = useState(false);
  const [resource, setResource] = useState<{ skill: SkillSummary; path: string; text: string; offset: number; hasMore: boolean; truncated: boolean } | null>(null);
  const [readingResource, setReadingResource] = useState(false);

  async function readResource(skill: SkillSummary, path: string, offset = 0) {
    setReadingResource(true); setError("");
    try {
      const page = await api.skillResource(skill.id, path, offset, skill.source === "workspace" ? workspace?.id : undefined);
      const text = page.text ?? `[二进制内容，base64] ${page.base64}`;
      setResource((previous) => ({ skill, path, text: offset && previous?.skill.id === skill.id && previous.path === path
        ? previous.text + text : text, offset: page.nextOffset, hasMore: page.hasMore, truncated: page.truncated }));
    } catch (requestError) { setError(requestError instanceof Error ? requestError.message : String(requestError)); }
    finally { setReadingResource(false); }
  }

  async function generateDraft() {
    if (!goal.trim()) { setError("请先描述 Skill 的用途。"); return; }
    if (form.content.trim() && !window.confirm("生成草稿会替换当前编辑内容，继续吗？")) return;
    if (!window.confirm("生成草稿会调用当前默认模型，可能产生费用。继续吗？")) return;
    setDrafting(true); setError("");
    try {
      const result = await api.draftSkill(goal.trim());
      setForm((current) => ({ ...current, content: result.content }));
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    } finally { setDrafting(false); }
  }

  async function selectArchive(file: File | null) {
    setArchive(file); setPreview(null); setError("");
    if (!file) return;
    setArchiveId(file.name.replace(/\.zip$/i, "").replace(/[^A-Za-z0-9_-]/g, "-"));
    try { setPreview(await api.previewSkillArchive(file)); }
    catch (requestError) { setError(requestError instanceof Error ? requestError.message : String(requestError)); }
  }

  async function installArchive() {
    if (!archive || !preview || !archiveId.trim()) return;
    setImporting(true); setError("");
    try {
      if (scope === "workspace" && !workspace) throw new Error("没有可用工作区");
      await api.importSkillArchive(archiveId.trim(), archive, scope === "workspace" ? workspace?.id : undefined);
      setArchive(null); setPreview(null); setArchiveId("");
      await refresh();
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    } finally { setImporting(false); }
  }

  useEffect(() => { void refresh(); }, []);

  async function refresh() {
    setLoading(true);
    setError("");
    try {
      const active = await api.activeWorkspace();
      const loaded = await api.skills(active.id);
      setItems(loaded); setWorkspace(active);
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    } finally {
      setLoading(false);
    }
  }

  async function save() {
    if (!form.id.trim() || !form.content.trim()) {
      setError("Skill ID 和内容不能为空");
      return;
    }
    setError("");
    try {
      if (scope === "workspace") {
        if (!workspace) throw new Error("没有可用工作区");
        await api.createWorkspaceSkill(workspace.id, form);
      } else await api.createSkill(form);
      setShowForm(false);
      setEditing(false);
      setForm(emptyForm);
      await refresh();
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    }
  }

  function edit(item: SkillSummary) {
    setForm({
      id: item.source === "workspace" ? item.id.slice("workspace:".length) : item.id,
      name: item.name || "",
      version: item.version || "0.1.0",
      description: item.description || "",
      content: item.content || "",
      enabled: item.enabled !== false,
    });
    setEditing(true);
    setScope(item.source === "workspace" ? "workspace" : "tenant");
    setError("");
    setShowForm(true);
  }

  async function action(task: () => Promise<unknown>) {
    setError("");
    try {
      await task();
      await refresh();
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : String(requestError));
    }
  }

  return (
    <div className="p-6">
      <PageHeader
        title="Skills"
        actions={
          <div className="flex gap-2">
            <label className="inline-flex cursor-pointer items-center gap-2 rounded-md border px-3 text-sm">
              <Upload className="size-4" /> 导入 ZIP
              <input type="file" accept=".zip,application/zip" className="sr-only" onChange={(event) => { void selectArchive(event.target.files?.[0] || null); event.target.value = ""; }} />
            </label>
            <Button variant="outline" onClick={() => void action(api.refreshSkills)}>
              <RefreshCw /> Reload
            </Button>
            <Button onClick={() => { setForm(emptyForm); setEditing(false); setError(""); setShowForm(true); }}>
              <Plus /> New Skill
            </Button>
          </div>
        }
      />
      {error ? <div className="mb-3 text-sm text-destructive">{error}</div> : null}

      <div className="mb-6 rounded-lg border bg-card p-4">
        <div className="mb-2 text-sm font-medium">企业场景模板（一键安装）</div>
        <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-4">
          {STARTER_TEMPLATES.map((tpl) => (
            <div key={tpl.id} className="flex flex-col justify-between rounded-md border bg-background p-3">
              <div>
                <div className="text-sm font-medium">{tpl.name}</div>
                <p className="mt-1 line-clamp-2 text-xs text-muted-foreground">{tpl.description}</p>
              </div>
              <Button
                size="sm"
                variant="outline"
                className="mt-3 w-full"
                onClick={() => void action(() => api.createSkill({ ...tpl, enabled: true }))}
              >
                安装模板
              </Button>
            </div>
          ))}
        </div>
      </div>

      {archive ? <div className="mb-6 space-y-3 rounded-lg border bg-card p-5">
        <div className="font-medium">预览 ZIP：{archive.name}</div>
        <label className="text-sm">保存范围： <select value={scope} onChange={(event) => setScope(event.target.value as "tenant" | "workspace")} className="rounded border bg-background p-1"><option value="tenant">当前租户</option><option value="workspace">当前工作区：{workspace?.name || "不可用"}</option></select></label>
        <div className="text-sm text-muted-foreground">导入内容不可信；不会自动执行脚本。新 Skill 默认禁用，启用前请审查内容。</div>
        <Label htmlFor="archive-id">Skill ID（租户内唯一）</Label>
        <Input id="archive-id" value={archiveId} onChange={(event) => setArchiveId(event.target.value)} />
        {preview ? <><div className="text-sm">文件：{preview.files.length}{preview.containsScripts ? "；包含 scripts/，请谨慎审查" : ""}</div>
          <ul className="max-h-40 overflow-auto text-xs text-muted-foreground">{preview.files.map((file) => <li key={file}>{file}</li>)}</ul>
          <Label>SKILL.md 内容</Label><pre className="max-h-64 overflow-auto whitespace-pre-wrap rounded border p-3 text-xs">{preview.instructions}</pre></> : <div>正在验证…</div>}
        <div className="flex gap-2"><Button disabled={!preview || importing || !archiveId.trim()} onClick={() => void installArchive()}>确认导入</Button>
          <Button variant="outline" onClick={() => { setArchive(null); setPreview(null); }}>取消</Button></div>
      </div> : null}
      {resource ? <div className="mb-6 space-y-2 rounded-lg border bg-card p-5"><div className="font-medium">{resource.skill.name} / {resource.path}</div>
        <pre className="max-h-72 overflow-auto whitespace-pre-wrap rounded border p-3 text-xs">{resource.text}</pre>
        {resource.truncated ? <div className="text-xs text-muted-foreground">资源超过读取上限，已截断。</div> : null}
        <div className="flex gap-2">{resource.hasMore ? <Button variant="outline" disabled={readingResource} onClick={() => void readResource(resource.skill, resource.path, resource.offset)}>读取下一页</Button> : null}
          <Button variant="outline" onClick={() => setResource(null)}>关闭</Button></div></div> : null}

      {showForm ? (
        <form className="mb-6 grid gap-4 rounded-lg border bg-card p-5 md:grid-cols-2" onSubmit={(event) => { event.preventDefault(); void save(); }}>
          <div className="font-medium md:col-span-2">{editing ? "Edit Skill" : "New Skill"}</div>
          <label className="text-sm md:col-span-2">保存范围： <select value={scope} disabled={editing} onChange={(event) => setScope(event.target.value as "tenant" | "workspace")} className="rounded border bg-background p-1"><option value="tenant">当前租户</option><option value="workspace">当前工作区：{workspace?.name || "不可用"}</option></select></label>
          <div className="space-y-2 md:col-span-2"><Label htmlFor="skill-goal">描述需求，让内置向导生成草稿</Label>
            <Textarea id="skill-goal" rows={3} value={goal} onChange={(event) => setGoal(event.target.value)} placeholder="例如：审阅 Java 项目变更，输出风险和测试建议" />
            <Button type="button" variant="outline" disabled={drafting} onClick={() => void generateDraft()}>{drafting ? "正在生成…" : "生成草稿"}</Button>
            <span className="ml-2 text-xs text-muted-foreground">生成后请先审查，点击保存才会写入。</span></div>
          <div className="space-y-1">
            <Label htmlFor="skill-id">ID</Label>
            <Input id="skill-id" value={form.id} disabled={editing} onChange={(event) => setForm({ ...form, id: event.target.value })} placeholder="my-skill" />
          </div>
          <div className="space-y-1">
            <Label htmlFor="skill-name">Name</Label>
            <Input id="skill-name" value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="skill-version">Version</Label>
            <Input id="skill-version" value={form.version} onChange={(event) => setForm({ ...form, version: event.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="skill-description">Description</Label>
            <Input id="skill-description" value={form.description} onChange={(event) => setForm({ ...form, description: event.target.value })} />
          </div>
          <div className="space-y-1 md:col-span-2">
            <Label htmlFor="skill-content">Instructions</Label>
            <Textarea id="skill-content" rows={12} value={form.content} onChange={(event) => setForm({ ...form, content: event.target.value })} placeholder="Describe when and how the agent should use this skill..." />
          </div>
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={form.enabled} onChange={(event) => setForm({ ...form, enabled: event.target.checked })} /> Enabled
          </label>
          <div className="flex gap-2 md:col-span-2">
            <Button type="submit"><Check /> Save</Button>
            <Button type="button" variant="outline" onClick={() => { setShowForm(false); setError(""); }}>Cancel</Button>
          </div>
        </form>
      ) : null}

      {loading ? (
        <div className="py-12 text-center text-sm text-muted-foreground">Loading...</div>
      ) : items.length === 0 ? (
        <PageEmpty title="No skills" description="Create a skill or add SKILL.md files to the skills directory" />
      ) : (
        <div className="flex flex-col gap-2">
          {items.map((item) => (
            <div key={item.id} className="flex items-center gap-3 rounded-lg border bg-card px-4 py-3">
              <div className="min-w-0 flex-1">
                <div className="font-medium">{item.name || item.id}</div>
                <div className="truncate text-sm text-muted-foreground">{item.description || "No description"}</div>
                {item.resources?.length ? <div className="mt-1 flex flex-wrap gap-2">{item.resources.map((path) =>
                  <button key={path} type="button" className="text-xs text-primary underline" onClick={() => void readResource(item, path)}>{path}</button>)}</div> : null}
              </div>
              <Badge>{item.enabled !== false ? "enabled" : "disabled"}</Badge>
              <Badge variant="outline">{item.source === "builtin" ? "系统内置" : item.source === "workspace" ? "工作区" : "租户"}</Badge>
              <Badge variant="outline">v{item.version}</Badge>
              <Button size="sm" variant="outline" onClick={() => void action(() => api.updateSkill(item.id, { enabled: item.enabled === false }, item.source === "workspace" ? workspace?.id : undefined))}>
                {item.enabled === false ? "Enable" : "Disable"}
              </Button>
              {item.source !== "builtin" ? <Button size="sm" variant="outline" onClick={() => edit(item)}>Edit</Button> : null}
              {item.source !== "builtin" ? <Button size="icon-sm" variant="ghost" onClick={() => setDeleteTarget(item)}>
                <Trash2 />
              </Button> : null}
            </div>
          ))}
        </div>
      )}
      <ConfirmDialog
        open={Boolean(deleteTarget)}
        title="移除这个 Skill？"
        description={deleteTarget ? `Skill ${deleteTarget.name || deleteTarget.id} 的文件和配置将被移除。` : undefined}
        confirmLabel="移除 Skill"
        destructive
        onOpenChange={(open) => !open && setDeleteTarget(null)}
        onConfirm={async () => {
          if (deleteTarget) await api.deleteSkill(deleteTarget.id, deleteTarget.source === "workspace" ? workspace?.id : undefined);
          setDeleteTarget(null);
          await refresh();
        }}
      />
    </div>
  );
}
