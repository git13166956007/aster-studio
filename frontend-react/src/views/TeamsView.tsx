import { useCallback, useEffect, useState } from "react";
import { ChevronDown, Mail, Plus, RefreshCw, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { api, type TeamMessageRecord, type TeamSummary, type TeamTaskSummary } from "@/utils/api";

export default function TeamsView() {
  const [items, setItems] = useState<TeamSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [name, setName] = useState("");
  const [goal, setGoal] = useState("");
  const [openTeam, setOpenTeam] = useState<string | null>(null);
  const [tasks, setTasks] = useState<Record<string, TeamTaskSummary[]>>({});
  const [taskTitle, setTaskTitle] = useState("");
  const [msgTo, setMsgTo] = useState("member:default");
  const [msgContent, setMsgContent] = useState("");
  const [drained, setDrained] = useState<Record<string, TeamMessageRecord[]>>({});

  const load = useCallback(async () => {
    setError("");
    try {
      setItems(await api.teams());
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载团队列表");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function loadTasks(teamId: string) {
    try {
      const list = await api.teamTasks(teamId);
      setTasks((prev) => ({ ...prev, [teamId]: list }));
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载任务板");
    }
  }

  async function createTeam() {
    if (!name.trim()) return;
    setError("");
    try {
      await api.createTeam({ name: name.trim(), goal: goal.trim(), maxConcurrentTasks: 4 });
      setName("");
      setGoal("");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建团队失败");
    }
  }

  async function removeTeam(teamId: string) {
    try {
      await api.deleteTeam(teamId);
      if (openTeam === teamId) setOpenTeam(null);
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "删除团队失败");
    }
  }

  async function createTask(teamId: string) {
    if (!taskTitle.trim()) return;
    await api.createTeamTask(teamId, { title: taskTitle.trim(), priority: 50 });
    setTaskTitle("");
    await loadTasks(teamId);
  }

  async function sendMsg(teamId: string) {
    if (!msgContent.trim()) return;
    await api.sendTeamMessage(teamId, { from: "user", to: msgTo.trim() || `team:${teamId}`, subject: "消息", content: msgContent.trim() });
    setMsgContent("");
  }

  async function drain(teamId: string) {
    const profileId = msgTo.replace(/^member:/, "").trim() || "default";
    const list = await api.drainTeamMessages(teamId, profileId, 20);
    setDrained((prev) => ({ ...prev, [teamId]: list }));
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-5xl px-5 py-7 sm:px-8">
        <PageHeader
          title="团队协作"
          actions={
            <Button size="sm" variant="outline" onClick={() => void load()}>
              <RefreshCw className="size-4" />刷新
            </Button>
          }
        />
        <form
          className="mb-5 flex flex-wrap gap-2"
          onSubmit={(e) => { e.preventDefault(); void createTeam(); }}
        >
          <Input className="max-w-56" placeholder="团队名称" value={name} onChange={(e) => setName(e.target.value)} />
          <Input className="min-w-48 flex-1" placeholder="团队目标" value={goal} onChange={(e) => setGoal(e.target.value)} />
          <Button type="submit" disabled={!name.trim()}>
            <Plus className="size-4" />新建团队
          </Button>
        </form>
        {error ? (
          <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>
        ) : null}
        {loading ? (
          <div className="py-12 text-center text-sm text-muted-foreground">加载中…</div>
        ) : items.length === 0 ? (
          <PageEmpty title="暂无团队" description="创建多智能体协作团队并管理任务板与邮箱" />
        ) : (
          <div className="space-y-3">
            {items.map((item) => {
              const isOpen = openTeam === item.id;
              const teamTasks = tasks[item.id] || [];
              return (
                <article key={item.id} className="overflow-hidden rounded-lg border bg-card">
                  <div className="flex items-center gap-3 px-4 py-3">
                    <button
                      type="button"
                      className="flex min-w-0 flex-1 items-center gap-3 text-left"
                      onClick={() => {
                        const next = isOpen ? null : item.id;
                        setOpenTeam(next);
                        if (next) void loadTasks(next);
                      }}
                    >
                      <ChevronDown className={`size-4 shrink-0 text-muted-foreground transition-transform ${isOpen ? "rotate-180" : ""}`} />
                      <div className="min-w-0 flex-1">
                        <div className="font-medium">{item.name}</div>
                        <p className="truncate text-xs text-muted-foreground">{item.goal || "未填写目标"}</p>
                      </div>
                      <span className="text-xs text-muted-foreground">{item.memberProfileIds?.length || 0} 成员 · 并发 {item.maxConcurrentTasks || 4}</span>
                    </button>
                    <Button size="icon-sm" variant="ghost" aria-label={`删除团队 ${item.name}`} onClick={() => void removeTeam(item.id)}>
                      <Trash2 className="size-4" />
                    </Button>
                  </div>
                  {isOpen ? (
                    <div className="space-y-5 border-t bg-muted/20 p-4">
                      <div>
                        <div className="mb-2 flex flex-wrap items-center gap-2">
                          <h3 className="text-sm font-medium">任务板</h3>
                          <Input className="h-8 max-w-xs" placeholder="新任务标题" value={taskTitle} onChange={(e) => setTaskTitle(e.target.value)} />
                          <Button size="sm" onClick={() => void createTask(item.id)}>添加任务</Button>
                          <Button size="sm" variant="outline" onClick={() => void api.claimTeamTask(item.id, "default").then(() => loadTasks(item.id)).catch((e) => setError(String(e)))}>认领下一项</Button>
                        </div>
                        {teamTasks.length === 0 ? (
                          <p className="text-xs text-muted-foreground">暂无任务。</p>
                        ) : (
                          <ul className="space-y-2">
                            {teamTasks.map((t) => (
                              <li key={t.id} className="flex flex-wrap items-center gap-2 rounded-md border bg-background px-3 py-2 text-sm">
                                <span className="font-medium">{t.title}</span>
                                <Badge variant="secondary">{t.status}</Badge>
                                {t.assignedTo ? <span className="text-xs text-muted-foreground">负责人：{t.assignedTo}</span> : null}
                                <div className="ml-auto flex gap-1">
                                  {t.status !== "COMPLETED" && t.status !== "FAILED" ? (
                                    <>
                                      <Button size="sm" variant="outline" onClick={() => void api.completeTeamTask(item.id, t.id, "done").then(() => loadTasks(item.id))}>完成</Button>
                                      <Button size="sm" variant="ghost" onClick={() => void api.failTeamTask(item.id, t.id, "failed").then(() => loadTasks(item.id))}>失败</Button>
                                    </>
                                  ) : null}
                                </div>
                              </li>
                            ))}
                          </ul>
                        )}
                      </div>
                      <div className="border-t pt-4">
                        <div className="mb-2 flex items-center gap-1.5 text-sm font-medium">
                          <Mail className="size-4" />成员邮箱
                        </div>
                        <div className="flex flex-wrap gap-2">
                          <Input className="h-8 max-w-44" placeholder="member:alice" value={msgTo} onChange={(e) => setMsgTo(e.target.value)} />
                          <Input className="h-8 min-w-40 flex-1" placeholder="消息内容" value={msgContent} onChange={(e) => setMsgContent(e.target.value)} />
                          <Button size="sm" onClick={() => void sendMsg(item.id)}>发送</Button>
                          <Button size="sm" variant="outline" onClick={() => void drain(item.id)}>收取消息</Button>
                        </div>
                        {(drained[item.id] || []).length > 0 ? (
                          <ul className="mt-2 space-y-1 text-xs text-muted-foreground">
                            {(drained[item.id] || []).map((m) => (
                              <li key={m.id} className="rounded border bg-background px-2.5 py-1.5">
                                <strong>{m.from}</strong> → {m.to}：{m.content}
                              </li>
                            ))}
                          </ul>
                        ) : null}
                      </div>
                    </div>
                  ) : null}
                </article>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
