import { useEffect, useState } from "react";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { ResourceGrid } from "@/components/ResourceGrid";
import { StatusBadge } from "@/components/StatusBadge";
import { api, type WorkspaceSummary } from "@/utils/api";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

export default function WorkspacesView() {
  const [items, setItems] = useState<WorkspaceSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [name, setName] = useState("");
  const [directory, setDirectory] = useState("");
  const [message, setMessage] = useState("");
  const [members, setMembers] = useState<Record<string, Array<{ userId: string; role: string }>>>({});
  const [memberUser, setMemberUser] = useState("");
  const [memberRole, setMemberRole] = useState("member");
  const [networkName, setNetworkName] = useState("");
  const [networkWorkspace, setNetworkWorkspace] = useState("");

  useEffect(() => {
    api.workspaces().then(setItems).catch(() => {}).finally(() => setLoading(false));
  }, []);

  async function create() {
    setMessage("");
    try {
      await api.createWorkspace({ name, directory, enabled: true, writeEnabled: true });
      setName("");
      setDirectory("");
      setLoading(true);
      setItems(await api.workspaces());
      window.dispatchEvent(new Event("aster:workspace-updated"));
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "创建工作区失败");
    } finally {
      setLoading(false);
    }
  }

  async function activate(id: string) {
    try {
      await api.activateWorkspace(id);
      setItems(await api.workspaces());
      window.dispatchEvent(new Event("aster:workspace-updated"));
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "切换工作区失败");
    }
  }

  async function loadMembers(id: string) {
    try {
      const values = await api.workspaceMembers(id);
      setMembers((current) => ({
        ...current,
        [id]: values.map((item) => ({ userId: item.userId, role: item.role })),
      }));
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "无法加载成员列表");
    }
  }

  async function addMember(id: string) {
    await api.addWorkspaceMember(id, memberUser, memberRole);
    setMemberUser("");
    await loadMembers(id);
  }

  async function removeMember(id: string, userId: string) {
    await api.removeWorkspaceMember(id, userId);
    await loadMembers(id);
  }

  async function saveNetwork(id: string) {
    try {
      await api.updateWorkspace(id, { networkName: networkName.trim() || null });
      setNetworkName("");
      setItems(await api.workspaces());
      setMessage("网络策略已保存");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "更新网络策略失败");
    }
  }

  return (
    <div className="h-full overflow-y-auto p-6">
      <PageHeader title="工作区" />
      <div className="mb-4 flex flex-wrap gap-2">
        <Input placeholder="名称" value={name} onChange={(event) => setName(event.target.value)} />
        <Input
          placeholder="目录（启用托管目录时由服务端决定）"
          value={directory}
          onChange={(event) => setDirectory(event.target.value)}
        />
        <Button onClick={() => void create()}>创建</Button>
      </div>
      {message ? <p className="mb-3 text-sm text-muted-foreground">{message}</p> : null}
      {loading ? (
        <div className="py-12 text-center text-sm text-muted-foreground">加载中…</div>
      ) : items.length === 0 ? (
        <PageEmpty title="暂无工作区" description="添加工作区配置以启用文件和命令工具" />
      ) : (
        <ResourceGrid>
          {items.map((item) => (
            <div key={item.id} className="rounded-lg border bg-card p-4">
              <div className="flex items-center justify-between gap-3">
                <div className="font-medium">{item.name}</div>
                {item.active ? <StatusBadge status="ACTIVE" /> : null}
              </div>
              <div className="mt-1 truncate font-mono text-xs text-muted-foreground">{item.directory}</div>
              <div className="mt-2 text-xs text-muted-foreground">
                写入：{item.writeEnabled ? "开启" : "关闭"} · 最大读取 {item.maxReadBytes}B
              </div>
              <div className="mt-3 flex flex-wrap gap-2">
                {!item.active ? (
                  <Button size="sm" variant="outline" onClick={() => void activate(item.id)}>设为当前</Button>
                ) : null}
                <Button size="sm" variant="outline" onClick={() => setNetworkWorkspace(networkWorkspace === item.id ? "" : item.id)}>
                  网络策略
                </Button>
                <Button size="sm" variant="outline" onClick={() => void loadMembers(item.id)}>成员</Button>
              </div>
              {networkWorkspace === item.id ? (
                <div className="mt-2 flex gap-2">
                  <Input
                    className="h-8"
                    placeholder="管理员维护的 Docker 网络（留空禁用）"
                    value={networkName}
                    onChange={(event) => setNetworkName(event.target.value)}
                  />
                  <Button size="sm" onClick={() => void saveNetwork(item.id)}>应用</Button>
                </div>
              ) : null}
              {members[item.id] ? (
                <div className="mt-3 space-y-2 border-t pt-3">
                  {members[item.id].map((member) => (
                    <div key={member.userId} className="flex items-center justify-between text-xs">
                      <span>{member.userId} · {member.role}</span>
                      <Button size="sm" variant="ghost" onClick={() => void removeMember(item.id, member.userId)}>移除</Button>
                    </div>
                  ))}
                  <div className="flex gap-2">
                    <Input
                      className="h-8"
                      placeholder="用户 ID"
                      value={memberUser}
                      onChange={(event) => setMemberUser(event.target.value)}
                    />
                    <select
                      className="rounded border bg-background px-2 text-xs"
                      value={memberRole}
                      onChange={(event) => setMemberRole(event.target.value)}
                    >
                      <option value="member">member</option>
                      <option value="viewer">viewer</option>
                      <option value="admin">admin</option>
                    </select>
                    <Button size="sm" onClick={() => void addMember(item.id)}>添加</Button>
                  </div>
                </div>
              ) : null}
            </div>
          ))}
        </ResourceGrid>
      )}
    </div>
  );
}
