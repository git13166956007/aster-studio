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
  const [members, setMembers] = useState<Record<string, Array<{userId: string; role: string}>>>({});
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
      setMessage(error instanceof Error ? error.message : "Unable to create workspace");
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
      setMessage(error instanceof Error ? error.message : "切换工作空间失败");
    }
  }

  async function loadMembers(id: string) {
    try {
      const values = await api.workspaceMembers(id);
      setMembers((current) => ({ ...current, [id]: values
        .map((item) => ({ userId: item.userId, role: item.role })) }));
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Unable to load members");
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
      setMessage("Network policy saved");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Unable to update network policy");
    }
  }

  return (
    <div className="p-6">
      <PageHeader title="Workspaces" />
      <div className="mb-4 flex flex-wrap gap-2">
        <Input placeholder="Name" value={name} onChange={(event) => setName(event.target.value)} />
        <Input placeholder="Directory (server managed root overrides this)" value={directory}
          onChange={(event) => setDirectory(event.target.value)} />
        <Button onClick={() => void create()}>Create</Button>
      </div>
      {message ? <p className="mb-3 text-sm text-destructive">{message}</p> : null}
      {loading ? (
        <div className="py-12 text-center text-sm text-muted-foreground">Loading...</div>
      ) : items.length === 0 ? (
        <PageEmpty title="No workspaces" description="Add workspace profiles to enable file and shell tools" />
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
                Write: {item.writeEnabled ? "on" : "off"} · {item.maxReadBytes}B read
              </div>
              {!item.active ? (
                <Button className="mt-3" size="sm" variant="outline"
                  onClick={() => void activate(item.id)}>Activate</Button>
              ) : null}
              <Button className="mt-2 ml-2" size="sm" variant="outline"
                onClick={() => setNetworkWorkspace(networkWorkspace === item.id ? "" : item.id)}>
                Network
              </Button>
              {networkWorkspace === item.id ? (
                <div className="mt-2 flex gap-2">
                  <Input className="h-8" placeholder="Admin-managed Docker network (blank = none)"
                    value={networkName} onChange={(event) => setNetworkName(event.target.value)} />
                  <Button size="sm" onClick={() => void saveNetwork(item.id)}>Apply</Button>
                </div>
              ) : null}
              <Button className="mt-2 ml-2" size="sm" variant="outline"
                onClick={() => void loadMembers(item.id)}>Members</Button>
              {members[item.id] ? (
                <div className="mt-3 space-y-2 border-t pt-3">
                  {members[item.id].map((member) => (
                    <div key={member.userId} className="flex items-center justify-between text-xs">
                      <span>{member.userId} · {member.role}</span>
                      <Button size="sm" variant="ghost"
                        onClick={() => void removeMember(item.id, member.userId)}>Remove</Button>
                    </div>
                  ))}
                  <div className="flex gap-2">
                    <Input className="h-8" placeholder="user ID" value={memberUser}
                      onChange={(event) => setMemberUser(event.target.value)} />
                    <select className="rounded border bg-background px-2 text-xs" value={memberRole}
                      onChange={(event) => setMemberRole(event.target.value)}>
                      <option value="member">member</option>
                      <option value="viewer">viewer</option>
                      <option value="admin">admin</option>
                    </select>
                    <Button size="sm" onClick={() => void addMember(item.id)}>Add</Button>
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
