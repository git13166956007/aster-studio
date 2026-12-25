import { useMemo, useState } from "react";
import { ChevronRight, File, Folder } from "lucide-react";
import { recordedFileChanges, type FileChangeStep } from "@/utils/recorded-file-changes";

type FolderNode = { name: string; path: string; folders: Map<string, FolderNode>; files: string[] };

function buildTree(paths: string[]): FolderNode {
  const root: FolderNode = { name: "", path: "", folders: new Map(), files: [] };
  for (const path of paths) {
    const parts = path.split("/");
    let current = root;
    for (const part of parts.slice(0, -1)) {
      let folder = current.folders.get(part);
      if (!folder) {
        folder = { name: part, path: current.path ? `${current.path}/${part}` : part, folders: new Map(), files: [] };
        current.folders.set(part, folder);
      }
      current = folder;
    }
    current.files.push(parts[parts.length - 1]);
  }
  return root;
}

function TreeNodes({ node, selected, onSelect }: { node: FolderNode; selected: string | null; onSelect: (path: string) => void }) {
  const folders = [...node.folders.values()].sort((a, b) => a.name.localeCompare(b.name));
  const files = [...node.files].sort((a, b) => a.localeCompare(b));
  return <ul className="space-y-0.5">
    {folders.map((folder) => <li key={`folder:${folder.path}`}>
      <details className="group/folder">
        <summary className="flex cursor-pointer list-none items-center gap-2 rounded px-2 py-1 text-xs hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring [&::-webkit-details-marker]:hidden">
          <ChevronRight className="size-3 shrink-0 text-muted-foreground transition-transform group-open/folder:rotate-90" aria-hidden="true" />
          <Folder className="size-4 shrink-0 text-muted-foreground" aria-hidden="true" /><span className="break-all">{folder.name}/</span>
        </summary>
        <div className="ml-3 border-l pl-2"><TreeNodes node={folder} selected={selected} onSelect={onSelect} /></div>
      </details>
    </li>)}
    {files.map((name) => {
      const path = node.path ? `${node.path}/${name}` : name;
      return <li key={`file:${path}`}><button type="button" aria-pressed={selected === path} onClick={() => onSelect(path)}
        className={`flex w-full items-center gap-2 rounded px-2 py-1 text-left text-xs focus-visible:ring-2 focus-visible:ring-ring ${selected === path ? "bg-muted" : "hover:bg-muted"}`}>
        <File className="size-4 shrink-0 text-muted-foreground" aria-hidden="true" /><span className="break-all">{name}</span>
      </button></li>;
    })}
  </ul>;
}

/** A view of recorded file writes, not a live filesystem browser. */
export function FileTree({ paths }: { paths: string[] }) {
  const tree = useMemo(() => buildTree(paths), [paths]);
  const [selected, setSelected] = useState<string | null>(null);
  if (!paths.length) return null;
  return <details className="my-2 rounded-xl border bg-card p-3">
    <summary className="cursor-pointer text-sm font-medium">本次回复记录的文件修改 · {paths.length}</summary>
    <p className="mt-2 text-xs text-muted-foreground">仅包含已确认成功的工作区写入和补丁（最多 500 个路径）；不包含 Shell 等其他方式。</p>
    <div className="mt-2 max-h-72 overflow-auto"><TreeNodes node={tree} selected={selected} onSelect={setSelected} /></div>
    {selected && paths.includes(selected) && <p className="mt-2 break-all border-t pt-2 font-mono text-xs text-muted-foreground">{selected}</p>}
  </details>;
}

export function RecordedFileTree({ steps }: { steps: FileChangeStep[] }) {
  const paths = useMemo(() => recordedFileChanges(steps), [steps]);
  return <FileTree paths={paths} />;
}
