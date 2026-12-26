import { useEffect, useRef, useState } from "react";
import { RefreshCw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { PageHeader } from "@/components/PageHeader";
import { api, type MemoryCharacterPage, type WorkspaceSummary } from "@/utils/api";

export default function MemoriesView() {
  const [workspaces, setWorkspaces] = useState<WorkspaceSummary[]>([]);
  const [workspaceId, setWorkspaceId] = useState("");
  const [document, setDocument] = useState<MemoryCharacterPage | null>(null);
  const [content, setContent] = useState("");
  const [message, setMessage] = useState("");
  const [userDocument, setUserDocument] = useState<MemoryCharacterPage | null>(null);
  const [userContent, setUserContent] = useState("");
  const [busy, setBusy] = useState(false);
  const [userBusy, setUserBusy] = useState(false);
  const workspaceRequest = useRef(0);
  const userRequest = useRef(0);

  useEffect(() => {
    api.workspaces().then((values) => {
      setWorkspaces(values);
      if (values[0]) {
        setWorkspaceId(values[0].id);
        void load(values[0].id, 0);
      }
    }).catch(() => {});
    void loadUser(0);
  }, []);

  async function load(id: string, nextOffset: number, version?: string) {
    const request = ++workspaceRequest.current;
    setBusy(true);
    setMessage("");
    try {
      const value = await api.workspaceMemoryCharacters(id, nextOffset, version);
      if (request !== workspaceRequest.current) return;
      setDocument(value);
      setContent(value.content);
    } catch (error) {
      if (request === workspaceRequest.current) setMessage(error instanceof Error ? error.message : "无法加载工作区 MEMORY.md");
    } finally {
      if (request === workspaceRequest.current) setBusy(false);
    }
  }

  async function save() {
    if (!workspaceId || !document || busy) return;
    if (content === document.content) { setMessage("没有修改"); return; }
    const request = ++workspaceRequest.current;
    setBusy(true);
    setMessage("");
    try {
      const saved = await api.replaceWorkspaceMemoryCharacters(workspaceId, document.version,
        document.offset, document.nextOffset, content);
      if (request !== workspaceRequest.current) return;
      setDocument(saved);
      setContent(saved.content);
      setMessage("工作区记忆已保存");
    } catch (error) {
      if (request === workspaceRequest.current) setMessage(error instanceof Error ? error.message : "无法保存工作区 MEMORY.md");
    } finally {
      if (request === workspaceRequest.current) setBusy(false);
    }
  }

  async function reindex() {
    if (!workspaceId || busy) return;
    setBusy(true);
    setMessage("");
    try {
      await api.reindexWorkspaceMemory(workspaceId);
      setMessage("已从 MEMORY.md 重建索引");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "重建索引失败");
    } finally {
      setBusy(false);
    }
  }

  async function saveUser() {
    if (!userDocument || userBusy) return;
    if (userContent === userDocument.content) { setMessage("没有修改"); return; }
    const request = ++userRequest.current;
    setUserBusy(true);
    try {
      const saved = await api.replaceUserMemoryCharacters(userDocument.version,
        userDocument.offset, userDocument.nextOffset, userContent);
      if (request !== userRequest.current) return;
      setUserDocument(saved);
      setUserContent(saved.content);
      setMessage("个人记忆已保存");
    } catch (error) {
      if (request === userRequest.current) setMessage(error instanceof Error ? error.message : "无法保存个人记忆");
    } finally {
      if (request === userRequest.current) setUserBusy(false);
    }
  }

  async function loadUser(nextOffset: number, version?: string) {
    const request = ++userRequest.current;
    setUserBusy(true);
    try {
      const value = await api.userMemoryCharacters(nextOffset, version);
      if (request !== userRequest.current) return;
      setUserDocument(value);
      setUserContent(value.content);
    } catch (error) {
      if (request === userRequest.current) setMessage(error instanceof Error ? error.message : "无法加载个人记忆");
    } finally {
      if (request === userRequest.current) setUserBusy(false);
    }
  }

  return (
    <div className="h-full overflow-y-auto p-6">
      <PageHeader title="记忆" />
      <div className="mb-8 rounded-lg border bg-card p-4">
        <div className="mb-2 flex flex-wrap items-center gap-2">
          <h2 className="font-medium">个人记忆（跨工作空间共享）</h2>
          <Button size="sm" disabled={!userDocument || userBusy || userDocument.content.includes("\r")} onClick={() => void saveUser()}>
            保存当前页
          </Button>
          <Button size="sm" variant="outline" disabled={!userDocument || userBusy || userDocument.offset <= 0}
            onClick={() => { if (userDocument && (userContent === userDocument.content || window.confirm("放弃未保存的修改？"))) void loadUser(Math.max(0, userDocument.offset - 4000), userDocument.version); }}>上一页</Button>
          <Button size="sm" variant="outline" disabled={!userDocument || userBusy || !userDocument.hasMore}
            onClick={() => { if (userDocument && (userContent === userDocument.content || window.confirm("放弃未保存的修改？"))) void loadUser(userDocument.nextOffset, userDocument.version); }}>下一页</Button>
        </div>
        <textarea
          className="min-h-36 w-full rounded border bg-background p-2 font-mono text-sm"
          value={userContent}
          disabled={!userDocument || userBusy || userDocument.content.includes("\r")}
          onChange={(event) => setUserContent(event.target.value)}
        />
        {userDocument ? (
          <p className="mt-2 text-xs text-muted-foreground">
            当前显示第 {userDocument.offset}-{userDocument.nextOffset} 字符，共 {userDocument.totalCharacters} 字符。保存仅替换该范围。
            {userDocument.content.includes("\r") ? " 包含 CRLF 换行符的页面为只读以保留原始换行。" : ""}
          </p>
        ) : null}
      </div>
      <div className="mb-4 flex flex-wrap items-center gap-2">
        <select
          className="rounded border bg-background px-2 py-1 text-sm"
          value={workspaceId}
          disabled={busy}
          onChange={(event) => {
            if (document && content !== document.content && !window.confirm("放弃未保存的修改？")) return;
            setDocument(null);
            setContent("");
            setWorkspaceId(event.target.value);
            void load(event.target.value, 0);
          }}
        >
          {workspaces.map((workspace) => (
            <option key={workspace.id} value={workspace.id}>{workspace.name}</option>
          ))}
        </select>
        <Button size="sm" disabled={!document || busy || document.content.includes("\r")} onClick={() => void save()}>
          保存当前页
        </Button>
        <Button size="sm" variant="outline" disabled={!workspaceId || busy} onClick={() => void reindex()}>
          <RefreshCw className="size-3.5" />重建索引
        </Button>
        <Button size="sm" variant="outline" disabled={!document || busy || document.offset <= 0}
          onClick={() => { if (document && (content === document.content || window.confirm("放弃未保存的修改？"))) void load(workspaceId, Math.max(0, document.offset - 4000), document.version); }}>上一页</Button>
        <Button size="sm" variant="outline" disabled={!document || busy || !document.hasMore}
          onClick={() => { if (document && (content === document.content || window.confirm("放弃未保存的修改？"))) void load(workspaceId, document.nextOffset, document.version); }}>下一页</Button>
        {message ? <span className="text-sm text-muted-foreground">{message}</span> : null}
      </div>
      <textarea
        className="min-h-[55vh] w-full rounded-lg border bg-background p-3 font-mono text-sm"
        value={content}
        disabled={!document || busy || document.content.includes("\r")}
        spellCheck={false}
        onChange={(event) => setContent(event.target.value)}
      />
      {document ? (
        <p className="mt-2 text-xs text-muted-foreground">
          当前显示第 {document.offset}-{document.nextOffset} 字符，共 {document.totalCharacters} 字符。保存仅替换该范围并校验整篇文档版本。
          {document.content.includes("\r") ? " 包含 CRLF 换行符的页面为只读以保留原始换行。" : ""}
        </p>
      ) : null}
    </div>
  );
}
