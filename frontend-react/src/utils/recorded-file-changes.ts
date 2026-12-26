export type FileChangeStep = {
  kind: string;
  label: string;
  arguments?: unknown;
  result?: unknown;
  denied?: boolean;
};

function safeRelativePath(value: unknown): string | null {
  if (typeof value !== "string" || value.length > 1024
      || [...value].some((character) => character.charCodeAt(0) < 32 || character.charCodeAt(0) === 127)) return null;
  const path = value.replaceAll("\\", "/");
  if (path.startsWith("/") || /^[a-zA-Z]:/.test(path)) return null;
  const parts = path.split("/").filter((part) => part && part !== ".");
  if (!parts.length || parts.length > 32 || parts.includes("..")) return null;
  return parts.join("/");
}

function record(value: unknown): Record<string, unknown> | null {
  if (typeof value === "string") {
    try { value = JSON.parse(value); } catch { return null; }
  }
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : null;
}

/** Only explicitly successful, recognized workspace writes are included; this is not a filesystem diff. */
export function recordedFileChanges(steps: FileChangeStep[]): string[] {
  const paths = new Set<string>();
  for (const step of steps) {
    if (step.kind !== "tool" || step.denied || step.result == null) continue;
    let path: string | null = null;
    if (step.label === "workspace_write_file") {
      const result = record(step.result);
      if (result && typeof result.bytes === "number" && result.bytes >= 0 && typeof result.version === "string") {
        path = safeRelativePath(result.path);
      }
    } else if (step.label === "workspace_patch" && typeof step.result === "string") {
      const args = record(step.arguments);
      const rawPath = args?.file;
      if (typeof rawPath === "string" && step.result.startsWith(`patched ${rawPath} (added=`)) path = safeRelativePath(rawPath);
    }
    if (path) paths.add(path);
    if (paths.size >= 500) break;
  }
  return [...paths].sort((a, b) => a.localeCompare(b));
}
