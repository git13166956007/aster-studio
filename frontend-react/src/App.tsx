import { lazy, Suspense, useEffect, useRef, useState } from "react";
import { Link, Route, Routes, useLocation, useNavigate } from "react-router-dom";
import {
  Activity,
  Bell,
  Bot,
  ChevronRight,
  Clock,
  Cpu,
  Database,
  Folder,
  Gauge,
  Library,
  MessageSquarePlus,
  MoreHorizontal,
  Package,
  PanelLeftClose,
  PanelLeftOpen,
  Plus,
  LoaderCircle,
  ScrollText,
  Server,
  Settings2,
  ShieldCheck,
  Trash2,
  Users,
  Workflow,
  Wrench,
} from "lucide-react";
import { api, type ConversationSummary, type RunSummary, type WorkspaceSummary } from "@/utils/api";
import { AUTH_REQUIRED_EVENT, getAuthToken, setAuthToken } from "@/utils/auth";
import { groupWorkspaceConversations } from "@/utils/workspace-conversations";
import { ConfirmDialog, PromptDialog } from "@/components/ConfirmDialog";
import { CommandPalette } from "@/components/CommandPalette";
import ChatView from "@/views/ChatView";
const PlansView = lazy(() => import("@/views/PlansView"));
const AgentsView = lazy(() => import("@/views/AgentsView"));
const ConversationsView = lazy(() => import("@/views/ConversationsView"));
const ModelsView = lazy(() => import("@/views/ModelsView"));
const ToolsView = lazy(() => import("@/views/ToolsView"));
const McpView = lazy(() => import("@/views/McpView"));
const SkillsView = lazy(() => import("@/views/SkillsView"));
const MemoriesView = lazy(() => import("@/views/MemoriesView"));
const WorkspacesView = lazy(() => import("@/views/WorkspacesView"));
const TeamsView = lazy(() => import("@/views/TeamsView"));
const RunsView = lazy(() => import("@/views/RunsView"));
const MetricsView = lazy(() => import("@/views/MetricsView"));
const AuditView = lazy(() => import("@/views/AuditView"));
const PluginsView = lazy(() => import("@/views/PluginsView"));
const SecurityView = lazy(() => import("@/views/SecurityView"));
const HooksView = lazy(() => import("@/views/HooksView"));
const WebhooksView = lazy(() => import("@/views/WebhooksView"));
const SchedulesView = lazy(() => import("@/views/SchedulesView"));

const settings = [
  { to: "/models", label: "模型", icon: Cpu },
  { to: "/tools", label: "工具", icon: Wrench },
  { to: "/mcp", label: "MCP 服务", icon: Server },
  { to: "/skills", label: "Skills", icon: Library },
  { to: "/agents", label: "智能体", icon: Bot },
  { to: "/workspaces", label: "工作区", icon: Folder },
  { to: "/teams", label: "团队协作", icon: Users },
  { to: "/memories", label: "记忆", icon: Database },
  { to: "/plans", label: "计划", icon: Workflow },
  { to: "/schedules", label: "定时任务", icon: Clock },
  { to: "/runs", label: "运行记录", icon: Activity },
  { to: "/metrics", label: "指标", icon: Gauge },
  { to: "/hooks", label: "生命周期钩子", icon: ShieldCheck },
  { to: "/webhooks", label: "通知与 Webhook", icon: Bell },
  { to: "/plugins", label: "插件管理", icon: Package },
  { to: "/audit", label: "审计日志", icon: ScrollText },
  { to: "/security", label: "安全与密钥", icon: ShieldCheck },
];

export default function App() {
  const location = useLocation();
  const navigate = useNavigate();
  const [conversations, setConversations] = useState<ConversationSummary[]>([]);
  const [runs, setRuns] = useState<RunSummary[]>([]);
  const [workspaces, setWorkspaces] = useState<WorkspaceSummary[]>([]);
  const [collapsedWorkspaces, setCollapsedWorkspaces] = useState<Set<string>>(() => new Set());
  const [workspaceBusy, setWorkspaceBusy] = useState(false);
  const [workspaceError, setWorkspaceError] = useState("");
  const [sidebarLoadError, setSidebarLoadError] = useState(false);
  const [createWorkspaceOpen, setCreateWorkspaceOpen] = useState(false);
  const [workspaceName, setWorkspaceName] = useState("");
  const [workspaceDirectory, setWorkspaceDirectory] = useState("");
  const [workspaceWritable, setWorkspaceWritable] = useState(false);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<ConversationSummary | null>(null);
  const [authDialogOpen, setAuthDialogOpen] = useState(false);
  const [authTokenInput, setAuthTokenInput] = useState("");
  const [sidebarOpen, setSidebarOpen] = useState(() => !window.matchMedia("(max-width: 767px)").matches);
  const settingsRef = useRef<HTMLDivElement>(null);
  const sidebarLoadSequence = useRef(0);
  const hasActiveRunRef = useRef(false);
  const selectedId = new URLSearchParams(location.search).get("conversationId");

  async function loadConversations() {
    const sequence = ++sidebarLoadSequence.current;
    const [conversationItems, runItems, workspaceItems] = await Promise.allSettled([api.conversations(), api.runs(), api.workspaces()]);
    if (sequence !== sidebarLoadSequence.current) return;
    if (conversationItems.status === "fulfilled") setConversations(conversationItems.value);
    if (runItems.status === "fulfilled") {
      setRuns(runItems.value);
      hasActiveRunRef.current = runItems.value.some((r) => r.status === "RUNNING" || r.status === "WAITING_APPROVAL");
    }
    if (workspaceItems.status === "fulfilled") setWorkspaces(workspaceItems.value);
    setSidebarLoadError(conversationItems.status === "rejected" || workspaceItems.status === "rejected");
  }

  useEffect(() => {
    void loadConversations();
  }, [location.pathname, location.search]);

  useEffect(() => {
    const refresh = () => void loadConversations();
    const onAuthRequired = () => {
      setAuthTokenInput(getAuthToken());
      setAuthDialogOpen(true);
    };
    let timer: number | undefined;
    const schedule = () => {
      if (timer !== undefined) window.clearTimeout(timer);
      if (document.visibilityState !== "visible") return;
      const delay = hasActiveRunRef.current ? 3000 : 30000;
      timer = window.setTimeout(() => {
        void loadConversations().finally(schedule);
      }, delay);
    };
    const onVisibility = () => {
      if (document.visibilityState === "visible") {
        void loadConversations().finally(schedule);
      } else if (timer !== undefined) {
        window.clearTimeout(timer);
      }
    };
    window.addEventListener("aster:conversation-updated", refresh);
    window.addEventListener("aster:workspace-updated", refresh);
    window.addEventListener(AUTH_REQUIRED_EVENT, onAuthRequired);
    document.addEventListener("visibilitychange", onVisibility);
    schedule();
    return () => {
      window.removeEventListener("aster:conversation-updated", refresh);
      window.removeEventListener("aster:workspace-updated", refresh);
      window.removeEventListener(AUTH_REQUIRED_EVENT, onAuthRequired);
      document.removeEventListener("visibilitychange", onVisibility);
      if (timer !== undefined) window.clearTimeout(timer);
    };
  }, []);

  const activeRunByConversation = new Map(
    runs
      .filter((run) => run.conversationId && run.status === "RUNNING")
      .sort((a, b) => String(b.startedAt || "").localeCompare(String(a.startedAt || "")))
      .map((run) => [run.conversationId as string, run]),
  );
  const orderedConversations = [...conversations].sort((a, b) => {
    const activeA = activeRunByConversation.get(a.id);
    const activeB = activeRunByConversation.get(b.id);
    if (activeA && activeB) {
      return String(activeB.startedAt || "").localeCompare(String(activeA.startedAt || ""));
    }
    if (activeA) return -1;
    if (activeB) return 1;
    return Date.parse(b.updatedAt) - Date.parse(a.updatedAt);
  });
  const { groups, unassigned } = groupWorkspaceConversations(workspaces, orderedConversations);
  const activeWorkspace = workspaces.find((workspace) => workspace.active && workspace.enabled !== false);

  async function activateWorkspace(workspace: WorkspaceSummary) {
    if (workspace.active) return;
    await api.activateWorkspace(workspace.id);
    setWorkspaces((items) => items.map((item) => ({ ...item, active: item.id === workspace.id })));
    window.dispatchEvent(new Event("aster:workspace-updated"));
  }

  async function openWorkspace(workspace: WorkspaceSummary) {
    if (workspaceBusy) return;
    setWorkspaceError("");
    setWorkspaceBusy(true);
    try {
      await activateWorkspace(workspace);
      setCollapsedWorkspaces((current) => {
        const next = new Set(current);
        next.delete(workspace.id);
        return next;
      });
    } catch (error) {
      setWorkspaceError(error instanceof Error ? error.message : "切换工作空间失败");
    } finally { setWorkspaceBusy(false); }
  }

  async function newConversation(workspace: WorkspaceSummary | undefined) {
    if (!workspace || workspaceBusy) return;
    setWorkspaceError("");
    setWorkspaceBusy(true);
    try {
      await activateWorkspace(workspace);
      const created = await api.createConversation(workspace.id);
      setCollapsedWorkspaces((current) => { const next = new Set(current); next.delete(workspace.id); return next; });
      await loadConversations();
      navigate(`/?conversationId=${encodeURIComponent(created.id)}`);
      if (window.matchMedia("(max-width: 767px)").matches) setSidebarOpen(false);
    } catch (error) {
      setWorkspaceError(error instanceof Error ? error.message : "新建会话失败");
    } finally { setWorkspaceBusy(false); }
  }

  async function selectConversation(conversation: ConversationSummary) {
    if (workspaceBusy) return;
    setWorkspaceError("");
    setWorkspaceBusy(true);
    try {
      const workspace = workspaces.find((item) => item.id === conversation.workspaceId);
      if (workspace && workspace.enabled !== false) await activateWorkspace(workspace);
      navigate(`/?conversationId=${encodeURIComponent(conversation.id)}`);
      if (window.matchMedia("(max-width: 767px)").matches) setSidebarOpen(false);
    } catch (error) {
      setWorkspaceError(error instanceof Error ? error.message : "打开会话失败");
    } finally { setWorkspaceBusy(false); }
  }

  async function createWorkspace() {
    if (!workspaceName.trim() || workspaceBusy) return;
    setWorkspaceError("");
    setWorkspaceBusy(true);
    try {
      const workspace = await api.createWorkspace({ name: workspaceName.trim(), directory: workspaceDirectory.trim(),
        enabled: true, writeEnabled: workspaceWritable });
      setWorkspaceName(""); setWorkspaceDirectory(""); setWorkspaceWritable(false); setCreateWorkspaceOpen(false);
      setCollapsedWorkspaces((current) => { const next = new Set(current); next.delete(workspace.id); return next; });
      await loadConversations();
      window.dispatchEvent(new Event("aster:workspace-updated"));
    } catch (error) {
      setWorkspaceError(error instanceof Error ? error.message : "创建工作空间失败");
    } finally { setWorkspaceBusy(false); }
  }

  useEffect(() => {
    const close = (event: PointerEvent) => {
      if (!settingsRef.current?.contains(event.target as Node)) setSettingsOpen(false);
    };
    window.addEventListener("pointerdown", close);
    return () => window.removeEventListener("pointerdown", close);
  }, []);

  async function deleteConversation(id: string) {
    try {
      await api.deleteConversation(id);
      setConversations((items) => items.filter((item) => item.id !== id));
      if (selectedId === id) navigate("/");
    } catch {
      void loadConversations();
    }
  }

  function conversationRow(conversation: ConversationSummary) {
    const active = location.pathname === "/" && selectedId === conversation.id;
    const running = activeRunByConversation.has(conversation.id);
    return <div key={conversation.id} className="group relative ml-[22px]">
      <button type="button" disabled={workspaceBusy}
        title={conversation.title || "新会话"}
        aria-current={active ? "page" : undefined}
        className={`flex h-9 w-full min-w-0 items-center gap-2 rounded-md pl-3 pr-9 text-left text-[13px] transition-colors focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-slate-500 ${
          active ? "bg-[#e5e8ec] font-medium text-[#212830]" : "text-[#606973] hover:bg-[#e9ecef] hover:text-[#303841]"
        }`}
        onClick={() => void selectConversation(conversation)}>
          {running ? <LoaderCircle aria-label="正在执行"
            className="size-3.5 shrink-0 animate-spin text-[#547694]" /> : null}
          <span className="truncate">{conversation.title || "新会话"}</span>
      </button>
      <button type="button" aria-label={`删除 ${conversation.title}`}
        className="absolute right-1 top-1 grid size-7 place-items-center rounded-md text-[#8a939c] opacity-0 transition hover:bg-[#dce1e5] hover:text-[#424b54] focus:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100 max-md:opacity-100"
        onClick={() => setDeleteTarget(conversation)}><Trash2 className="size-3.5" /></button>
    </div>;
  }

  return (
    <div className="flex h-full overflow-hidden bg-[#f7f9fb] text-slate-900">
      {sidebarOpen ? (
        <aside className="absolute inset-y-0 left-0 z-40 flex w-[280px] shrink-0 flex-col border-r border-[#e4e8eb] bg-[#f5f7f8] shadow-lg md:relative md:inset-auto md:shadow-none">
          <div className="flex h-[68px] shrink-0 items-center justify-between px-4">
            <button
              className="flex min-w-0 flex-1 items-center gap-2.5 rounded-md px-1 py-2 text-left text-[14px] font-semibold tracking-[-0.02em] text-[#29323a] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-500"
              onClick={() => navigate("/")}
            >
              <img src="/favicon.svg?v=3" alt="" className="size-7 rounded-[8px]" />
              Aster Studio
            </button>
            <button
              aria-label="收起侧栏"
              title="收起侧栏"
              className="grid size-8 place-items-center rounded-md text-[#8a949d] hover:bg-[#e8ecef] hover:text-[#35414a] focus-visible:outline-2 focus-visible:outline-slate-500"
              onClick={() => setSidebarOpen(false)}
            >
              <PanelLeftClose className="size-4" />
            </button>
          </div>

          <div className="px-4 pb-5">
            <button
              className="flex h-10 w-full items-center gap-2.5 rounded-lg border border-[#dce2e7] bg-white px-3 text-[13px] font-medium text-[#35414a] shadow-[0_1px_2px_rgba(31,45,61,0.04)] transition-colors hover:border-[#c8d1d8] hover:bg-[#fbfcfd] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-500 disabled:opacity-50"
              onClick={() => void newConversation(activeWorkspace)} disabled={!activeWorkspace || workspaceBusy}
            >
              <MessageSquarePlus className="size-4 text-[#6d7f8d]" />
              新聊天
            </button>
          </div>

          <div className="flex shrink-0 items-center justify-between px-5 pb-2 text-[12px] font-medium text-[#8a949d]">
            <span>项目</span>
            <button type="button" aria-label="新建工作空间" title="新建工作空间"
              className="grid size-7 place-items-center rounded-md text-[#8a949d] hover:bg-[#e6eaed] hover:text-[#34404a] focus-visible:outline-2 focus-visible:outline-slate-500"
              onClick={() => { setWorkspaceError(""); setCreateWorkspaceOpen((open) => !open); }}>
              <Plus className="size-4" />
            </button>
          </div>
          <div className="min-h-0 flex-1 space-y-2 overflow-y-auto px-3 pb-4">
            {createWorkspaceOpen ? <form className="mx-1 mb-3 space-y-2 rounded-lg border border-slate-200 bg-white p-3"
              onSubmit={(event) => { event.preventDefault(); void createWorkspace(); }}>
              <div className="text-xs font-semibold text-slate-700">新建工作空间</div>
              <label className="block text-xs text-slate-600">名称
                <input required value={workspaceName} onChange={(event) => setWorkspaceName(event.target.value)}
                  className="mt-1 w-full rounded-md border border-slate-200 px-2 py-1.5 text-sm outline-none focus:border-slate-500" />
              </label>
              <label className="block text-xs text-slate-600">服务器文件夹路径
                <input value={workspaceDirectory} onChange={(event) => setWorkspaceDirectory(event.target.value)}
                  placeholder="托管目录可留空" className="mt-1 w-full rounded-md border border-slate-200 px-2 py-1.5 text-sm outline-none focus:border-slate-500" />
              </label>
              <p className="text-[11px] leading-4 text-slate-500">使用服务器上的目录；启用托管目录时路径由服务器决定，否则需要填写。</p>
              <label className="flex items-center gap-2 text-xs text-slate-600">
                <input type="checkbox" checked={workspaceWritable} onChange={(event) => setWorkspaceWritable(event.target.checked)} />允许工作空间写入
              </label>
              <div className="flex justify-end gap-2 text-xs">
                <button type="button" className="rounded-md px-2 py-1.5 hover:bg-slate-100" onClick={() => setCreateWorkspaceOpen(false)}>取消</button>
                <button type="submit" disabled={workspaceBusy || !workspaceName.trim()} className="rounded-md bg-slate-900 px-2.5 py-1.5 text-white disabled:opacity-50">创建</button>
              </div>
            </form> : null}
            {workspaceError ? <p role="alert" className="mx-2 mb-2 break-words text-xs leading-5 text-red-700">{workspaceError}</p> : null}
            {sidebarLoadError ? <p role="status" className="mx-2 mb-2 text-xs leading-5 text-red-700">列表刷新失败，正在重试。</p> : null}
            {workspaces.map((workspace) => {
              const collapsed = collapsedWorkspaces.has(workspace.id);
              const entries = groups.get(workspace.id) || [];
              return <section key={workspace.id} className="space-y-0.5">
                <div className="group flex h-9 items-center rounded-md hover:bg-[#e9edef]">
                  <button type="button" aria-expanded={!collapsed}
                    aria-label={`${collapsed ? "展开" : "折叠"} ${workspace.name}`}
                    className="ml-0.5 grid size-7 shrink-0 place-items-center rounded-md text-[#98a2a9] hover:bg-[#dce2e6] hover:text-[#4d5b65] focus-visible:outline-2 focus-visible:outline-slate-500"
                    onClick={() => setCollapsedWorkspaces((current) => {
                      const next = new Set(current);
                      if (next.has(workspace.id)) next.delete(workspace.id); else next.add(workspace.id);
                      return next;
                    })}>
                    <ChevronRight className={`size-3.5 transition-transform motion-reduce:transition-none ${collapsed ? "" : "rotate-90"}`} />
                  </button>
                  <button type="button" disabled={workspaceBusy || workspace.enabled === false}
                    title={`${workspace.directory} · 切换工作空间`}
                    className="flex h-full min-w-0 flex-1 items-center gap-2 rounded-md text-left text-[13px] font-medium text-[#414c55] focus-visible:outline-2 focus-visible:outline-slate-500 disabled:opacity-50"
                    onClick={() => void openWorkspace(workspace)}>
                    <Folder className={`size-4 shrink-0 ${workspace.active ? "text-[#678398]" : "text-[#98a3ab]"}`} />
                    <span className="truncate">{workspace.name}</span>
                    {workspace.active ? <span title="当前工作空间" aria-label="当前工作空间" className="ml-auto size-1.5 shrink-0 rounded-full bg-[#7d98aa]" /> : null}
                  </button>
                  <button type="button" disabled={workspaceBusy || workspace.enabled === false}
                    aria-label={`在 ${workspace.name} 中新建会话`} title="新建会话"
                    className="mr-0.5 grid size-7 shrink-0 place-items-center rounded-md text-[#8a969f] opacity-0 hover:bg-[#dce2e6] hover:text-[#34404a] focus:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100 disabled:opacity-40 max-md:opacity-100"
                    onClick={() => void newConversation(workspace)}><Plus className="size-4" /></button>
                </div>
                {!collapsed ? <div className="space-y-0.5">
                  {entries.map(conversationRow)}
                  {!entries.length ? <p className="ml-[34px] px-2 py-2 text-xs text-[#a1aab1]">还没有会话</p> : null}
                </div> : null}
              </section>;
            })}
            {unassigned.length ? <section className="pt-2">
              <button type="button" aria-expanded={!collapsedWorkspaces.has("__unassigned__")}
                className="flex h-9 w-full items-center gap-2 rounded-md px-2 text-left text-[13px] font-medium text-[#697680] hover:bg-[#e9edef] focus-visible:outline-2 focus-visible:outline-slate-500"
                onClick={() => setCollapsedWorkspaces((current) => {
                  const next = new Set(current);
                  if (next.has("__unassigned__")) next.delete("__unassigned__"); else next.add("__unassigned__");
                  return next;
                })}>
                <ChevronRight className={`size-3.5 ${collapsedWorkspaces.has("__unassigned__") ? "" : "rotate-90"}`} />
                <Folder className="size-4 text-[#a0aab2]" />未归属 <span className="ml-auto text-xs font-normal text-[#9aa4ab]">{unassigned.length}</span>
              </button>
              {!collapsedWorkspaces.has("__unassigned__") ? unassigned.map(conversationRow) : null}
            </section> : null}
            {!workspaces.length ? <p className="px-3 py-6 text-xs leading-5 text-slate-400">暂无可用工作空间，点击上方加号创建。</p> : null}
            {conversations.length >= 200 ? <p className="px-3 py-2 text-[11px] text-slate-400">显示最近 200 个会话。</p> : null}
          </div>

          <div ref={settingsRef} className="relative border-t border-[#e5e9ec] px-3 py-3">
            {settingsOpen ? (
              <div className="absolute bottom-14 left-2 right-2 max-h-[70vh] overflow-y-auto rounded-xl border border-slate-200 bg-white p-1.5 shadow-xl shadow-slate-900/10">
                {settings.map(({ to, label, icon: Icon }) => (
                  <Link
                    key={to}
                    to={to}
                    className="flex items-center gap-2.5 rounded-lg px-2.5 py-2 text-[13px] text-slate-700 hover:bg-slate-100"
                    onClick={() => setSettingsOpen(false)}
                  >
                    <Icon className="size-4 text-slate-500" />
                    {label}
                    <ChevronRight className="ml-auto size-3.5 text-slate-300" />
                  </Link>
                ))}
                <Link
                  to="/conversations"
                  className="flex items-center gap-2.5 rounded-lg px-2.5 py-2 text-[13px] text-slate-700 hover:bg-slate-100"
                  onClick={() => setSettingsOpen(false)}
                >
                  <MoreHorizontal className="size-4 text-slate-500" />
                  全部会话
                </Link>
              </div>
            ) : null}
            <button
              className="flex h-9 w-full items-center gap-2.5 rounded-md px-3 text-[13px] font-medium text-[#697680] hover:bg-[#e9edef] hover:text-[#35414a] focus-visible:outline-2 focus-visible:outline-slate-500"
              onClick={() => setSettingsOpen((open) => !open)}
            >
              <Settings2 className="size-4" />
              设置
            </button>
          </div>
        </aside>
      ) : (
        <button
          aria-label="展开侧栏"
          className="absolute left-3 top-3 z-30 grid size-9 place-items-center rounded-lg border border-slate-200 bg-white text-slate-600 shadow-sm"
          onClick={() => setSidebarOpen(true)}
        >
          <PanelLeftOpen className="size-4" />
        </button>
      )}

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        title="删除这个会话？"
        description={deleteTarget ? `“${deleteTarget.title || "新会话"}”及其中的消息将被移除。` : undefined}
        confirmLabel="删除会话"
        destructive
        onOpenChange={(open) => !open && setDeleteTarget(null)}
        onConfirm={async () => {
          if (deleteTarget) await deleteConversation(deleteTarget.id);
          setDeleteTarget(null);
        }}
      />

      <PromptDialog
        open={authDialogOpen}
        title="需要访问凭据"
        description="当前后端已启用认证，请输入 API Key 或 OIDC Bearer Token 以继续访问。"
        placeholder="API Key 或 Bearer Token"
        inputType="password"
        value={authTokenInput}
        onValueChange={setAuthTokenInput}
        onOpenChange={setAuthDialogOpen}
        onSubmit={async () => {
          setAuthToken(authTokenInput);
          setAuthDialogOpen(false);
          await loadConversations();
        }}
      />

      <CommandPalette />
      <main className="relative min-w-0 flex-1 overflow-hidden">
        <Suspense fallback={<div className="p-6 text-sm text-slate-500">加载中…</div>}><Routes>
          <Route path="/" element={<ChatView />} />
          <Route path="/conversations" element={<ConversationsView />} />
          <Route path="/runs" element={<RunsView />} />
          <Route path="/plans" element={<PlansView />} />
          <Route path="/agents" element={<AgentsView />} />
          <Route path="/models" element={<ModelsView />} />
          <Route path="/tools" element={<ToolsView />} />
          <Route path="/mcp" element={<McpView />} />
          <Route path="/skills" element={<SkillsView />} />
          <Route path="/memories" element={<MemoriesView />} />
          <Route path="/workspaces" element={<WorkspacesView />} />
          <Route path="/teams" element={<TeamsView />} />
          <Route path="/metrics" element={<MetricsView />} />
          <Route path="/plugins" element={<PluginsView />} />
          <Route path="/hooks" element={<HooksView />} />
          <Route path="/webhooks" element={<WebhooksView />} />
          <Route path="/schedules" element={<SchedulesView />} />
          <Route path="/audit" element={<AuditView />} />
          <Route path="/security" element={<SecurityView />} />
        </Routes></Suspense>
      </main>
    </div>
  );
}
