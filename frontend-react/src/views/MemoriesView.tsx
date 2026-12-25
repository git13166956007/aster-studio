import { useEffect, useRef, useState } from "react";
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
      if (request === workspaceRequest.current) setMessage(error instanceof Error ? error.message : "Unable to load MEMORY.md");
    } finally {
      if (request === workspaceRequest.current) setBusy(false);
    }
  }

  async function save() {
    if (!workspaceId || !document || busy) return;
    if (content === document.content) { setMessage("No changes"); return; }
    const request = ++workspaceRequest.current;
    setBusy(true);
    setMessage("");
    try {
      const saved = await api.replaceWorkspaceMemoryCharacters(workspaceId, document.version,
        document.offset, document.nextOffset, content);
      if (request !== workspaceRequest.current) return;
      setDocument(saved);
      setContent(saved.content);
      setMessage("Saved");
    } catch (error) {
      if (request === workspaceRequest.current) setMessage(error instanceof Error ? error.message : "Unable to save MEMORY.md");
    } finally {
      if (request === workspaceRequest.current) setBusy(false);
    }
  }

  async function saveUser() {
    if (!userDocument || userBusy) return;
    if (userContent === userDocument.content) { setMessage("No changes"); return; }
    const request = ++userRequest.current;
    setUserBusy(true);
    try {
      const saved = await api.replaceUserMemoryCharacters(userDocument.version,
        userDocument.offset, userDocument.nextOffset, userContent);
      if (request !== userRequest.current) return;
      setUserDocument(saved);
      setUserContent(saved.content);
      setMessage("User memory saved");
    } catch (error) {
      if (request === userRequest.current) setMessage(error instanceof Error ? error.message : "Unable to save user memory");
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
      if (request === userRequest.current) setMessage(error instanceof Error ? error.message : "Unable to load user memory");
    } finally {
      if (request === userRequest.current) setUserBusy(false);
    }
  }

  return (
    <div className="p-6">
      <PageHeader title="Workspace memory" />
      <div className="mb-8 rounded-lg border bg-card p-4">
        <div className="mb-2 flex items-center gap-2">
          <h2 className="font-medium">Personal memory (shared across your workspaces)</h2>
          <Button size="sm" disabled={!userDocument || userBusy || userDocument.content.includes("\r")} onClick={() => void saveUser()}>
            Save page
          </Button>
          <Button size="sm" variant="outline" disabled={!userDocument || userBusy || userDocument.offset <= 0}
            onClick={() => { if (userDocument && (userContent === userDocument.content || window.confirm("Discard unsaved changes?"))) void loadUser(Math.max(0, userDocument.offset - 4000), userDocument.version); }}>Previous page</Button>
          <Button size="sm" variant="outline" disabled={!userDocument || userBusy || !userDocument.hasMore}
            onClick={() => { if (userDocument && (userContent === userDocument.content || window.confirm("Discard unsaved changes?"))) void loadUser(userDocument.nextOffset, userDocument.version); }}>Next page</Button>
        </div>
        <textarea
          className="min-h-36 w-full rounded border bg-background p-2 font-mono text-sm"
          value={userContent}
          disabled={!userDocument || userBusy || userDocument.content.includes("\r")}
          onChange={(event) => setUserContent(event.target.value)}
        />
        {userDocument ? (
          <p className="mt-2 text-xs text-muted-foreground">
            Showing characters {userDocument.offset}-{userDocument.nextOffset} of {userDocument.totalCharacters}.
            Save page replaces only this range.
            {userDocument.content.includes("\r") ? " CRLF pages are read-only to preserve line endings." : ""}
          </p>
        ) : null}
      </div>
      <div className="mb-4 flex flex-wrap items-center gap-2">
        <select
          className="rounded border bg-background px-2 py-1 text-sm"
          value={workspaceId}
          disabled={busy}
          onChange={(event) => {
            if (document && content !== document.content && !window.confirm("Discard unsaved changes?")) return;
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
          Save page
        </Button>
        <Button size="sm" variant="outline" disabled={!document || busy || document.offset <= 0}
          onClick={() => { if (document && (content === document.content || window.confirm("Discard unsaved changes?"))) void load(workspaceId, Math.max(0, document.offset - 4000), document.version); }}>Previous page</Button>
        <Button size="sm" variant="outline" disabled={!document || busy || !document.hasMore}
          onClick={() => { if (document && (content === document.content || window.confirm("Discard unsaved changes?"))) void load(workspaceId, document.nextOffset, document.version); }}>Next page</Button>
        {message ? <span className="text-sm text-muted-foreground">{message}</span> : null}
      </div>
      <textarea
        className="min-h-[60vh] w-full rounded-lg border bg-background p-3 font-mono text-sm"
        value={content}
        disabled={!document || busy || document.content.includes("\r")}
        spellCheck={false}
        onChange={(event) => setContent(event.target.value)}
      />
      {document ? (
        <p className="mt-2 text-xs text-destructive">
          Showing characters {document.offset}-{document.nextOffset} of {document.totalCharacters}.
          Save page only replaces this range and checks the full-document version.
          {document.content.includes("\r") ? " CRLF pages are read-only to preserve line endings." : ""}
        </p>
      ) : null}
    </div>
  );
}
