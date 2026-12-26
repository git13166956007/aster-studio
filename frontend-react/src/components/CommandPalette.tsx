import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Activity,
  BarChart3,
  Cpu,
  FolderGit2,
  Library,
  MessageSquarePlus,
  Plug,
  ShieldCheck,
  Webhook,
  Wrench,
  FileSearch,
} from "lucide-react";
import {
  CommandDialog,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from "@/components/ui/command";

const actions = [
  { label: "新建对话", path: "/", icon: MessageSquarePlus, keywords: "new chat ask" },
  { label: "运行记录与 Diff 回滚", path: "/runs", icon: Activity, keywords: "runs diff rewind checkpoint" },
  { label: "模型与分层路由", path: "/models", icon: Cpu, keywords: "models grok claude gemini routing" },
  { label: "工具管理", path: "/tools", icon: Wrench, keywords: "tools" },
  { label: "生命周期钩子 (Hooks)", path: "/hooks", icon: ShieldCheck, keywords: "hooks pre post stop" },
  { label: "统计、缓存与配额", path: "/metrics", icon: BarChart3, keywords: "metrics cost token quota cache" },
  { label: "工作区与 Worktree", path: "/workspaces", icon: FolderGit2, keywords: "workspace git worktree" },
  { label: "Skills 技能", path: "/skills", icon: Library, keywords: "skills" },
  { label: "MCP 服务", path: "/mcp", icon: Plug, keywords: "mcp server" },
  { label: "Webhooks 通知", path: "/webhooks", icon: Webhook, keywords: "webhook feishu slack" },
  { label: "安全与 API Key", path: "/security", icon: ShieldCheck, keywords: "security auth api key" },
  { label: "审计日志", path: "/audit", icon: FileSearch, keywords: "audit log" },
] as const;

export function CommandPalette() {
  const [open, setOpen] = useState(false);
  const navigate = useNavigate();

  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        setOpen((prev) => !prev);
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  return (
    <CommandDialog
      open={open}
      onOpenChange={setOpen}
      title="快捷命令面板"
      description="搜索并跳转到 Aster Studio 的功能页面"
    >
      <CommandInput placeholder="输入页面名称或关键词…（Cmd+K / Ctrl+K）" />
      <CommandList>
        <CommandEmpty>没有匹配的命令。</CommandEmpty>
        <CommandGroup heading="快速跳转">
          {actions.map(({ label, path, icon: Icon, keywords }) => (
            <CommandItem
              key={path}
              value={`${label} ${keywords}`}
              onSelect={() => {
                setOpen(false);
                navigate(path);
              }}
            >
              <Icon />
              <span>{label}</span>
            </CommandItem>
          ))}
        </CommandGroup>
      </CommandList>
    </CommandDialog>
  );
}
