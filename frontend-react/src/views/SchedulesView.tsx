import { useCallback, useEffect, useState } from "react";
import { Clock, Play, Plus, RefreshCw, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { dateTime } from "@/components/RunPresentation";
import { api, type ScheduledJobRecord } from "@/utils/api";

const emptyForm = { name: "", cronExpression: "0 9 * * *", mode: "chat", prompt: "", enabled: true };

export default function SchedulesView() {
  const [items, setItems] = useState<ScheduledJobRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [showForm, setShowForm] = useState(false);
  const [form, setForm] = useState(emptyForm);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    setError("");
    try {
      setItems(await api.schedules());
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载定时任务");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function save() {
    if (!form.name.trim() || !form.prompt.trim() || !form.cronExpression.trim()) return;
    setError("");
    setNotice("");
    try {
      await api.createSchedule({
        name: form.name.trim(),
        cronExpression: form.cronExpression.trim(),
        mode: form.mode,
        prompt: form.prompt.trim(),
        enabled: form.enabled,
      });
      setForm(emptyForm);
      setShowForm(false);
      setNotice("定时任务已创建");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建定时任务失败");
    }
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-5xl px-5 py-7 sm:px-8">
        <PageHeader
          title="定时任务"
          actions={
            <div className="flex gap-2">
              <Button size="sm" variant="outline" onClick={() => void load()}>
                <RefreshCw className="size-4" />刷新
              </Button>
              <Button size="sm" onClick={() => setShowForm((v) => !v)}>
                <Plus className="size-4" />新建任务
              </Button>
            </div>
          }
        />
        <p className="mb-4 text-sm text-muted-foreground">
          支持标准 5 位或 6 位 Cron 表达式自动触发智能体巡检、汇总或排障任务，完成后可自动推送 Webhook 通知。
        </p>
        {notice ? <div className="mb-4 rounded-md border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div> : null}
        {error ? <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div> : null}

        {showForm ? (
          <form className="mb-6 grid gap-4 rounded-lg border bg-card p-5 md:grid-cols-2" onSubmit={(e) => { e.preventDefault(); void save(); }}>
            <div className="space-y-1">
              <Label>任务名称</Label>
              <Input placeholder="例如：每日构建健康巡检" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label>Cron 表达式</Label>
              <Input placeholder="0 9 * * *（每天 09:00）" value={form.cronExpression} onChange={(e) => setForm({ ...form, cronExpression: e.target.value })} />
            </div>
            <div className="space-y-1">
              <Label>执行模式</Label>
              <select className="h-9 w-full rounded-md border bg-background px-3 text-sm" value={form.mode} onChange={(e) => setForm({ ...form, mode: e.target.value })}>
                <option value="chat">Ask（只读问答）</option>
                <option value="planning">Plan（分析规划）</option>
                <option value="execution">Build（执行任务）</option>
              </select>
            </div>
            <div className="flex items-end text-sm">
              <label className="flex items-center gap-2">
                <input type="checkbox" checked={form.enabled} onChange={(e) => setForm({ ...form, enabled: e.target.checked })} />创建后立即启用
              </label>
            </div>
            <div className="space-y-1 md:col-span-2">
              <Label>任务指令</Label>
              <Textarea rows={4} placeholder="描述每次触发时希望智能体执行的任务…" value={form.prompt} onChange={(e) => setForm({ ...form, prompt: e.target.value })} />
            </div>
            <div className="flex gap-2 md:col-span-2">
              <Button type="submit" size="sm">保存任务</Button>
              <Button type="button" size="sm" variant="outline" onClick={() => setShowForm(false)}>取消</Button>
            </div>
          </form>
        ) : null}

        {loading ? (
          <p className="py-12 text-center text-sm text-muted-foreground">加载中…</p>
        ) : items.length === 0 ? (
          <PageEmpty title="暂无定时任务" description="创建 Cron 任务以自动执行日常巡检或报告生成。" />
        ) : (
          <div className="space-y-3">
            {items.map((item) => (
              <div key={item.id} className="flex flex-wrap items-center gap-3 rounded-lg border bg-card px-4 py-3">
                <Clock className="size-4 shrink-0 text-muted-foreground" />
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-medium">{item.name}</span>
                    <Badge variant="outline" className="font-mono text-xs">{item.cronExpression}</Badge>
                    <Badge variant="secondary">{item.mode}</Badge>
                    {item.lastStatus ? <Badge variant={item.lastStatus === "FAILED" ? "destructive" : "outline"}>{item.lastStatus}</Badge> : null}
                  </div>
                  <p className="mt-1 truncate text-xs text-muted-foreground">{item.prompt}</p>
                  {item.lastRunAt ? (
                    <div className="mt-1 text-xs text-muted-foreground">上次触发：{dateTime(item.lastRunAt)}</div>
                  ) : null}
                </div>
                <Button size="sm" variant="outline" onClick={() => void api.runScheduleNow(item.id).then(() => { setNotice("已触发执行"); return load(); })}>
                  <Play className="size-3.5" />立即运行
                </Button>
                <Button size="sm" variant="outline" onClick={() => void api.updateSchedule(item.id, { enabled: !item.enabled }).then(load)}>
                  {item.enabled ? "停用" : "启用"}
                </Button>
                <Button size="icon-sm" variant="ghost" onClick={() => void api.deleteSchedule(item.id).then(load)}>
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
