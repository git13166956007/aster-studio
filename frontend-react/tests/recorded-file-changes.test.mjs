import { test } from "node:test";
import { deepStrictEqual } from "node:assert/strict";
import { recordedFileChanges } from "../src/utils/recorded-file-changes.ts";

test("includes only successful recognized file writes and patches", () => {
  deepStrictEqual(recordedFileChanges([
    { kind: "tool", label: "workspace_write_file", result: JSON.stringify({ path: "src/a.ts", bytes: 4, version: "hash" }) },
    { kind: "tool", label: "workspace_write_file", result: { path: "src/a.ts", bytes: 4, version: "hash" } },
    { kind: "tool", label: "workspace_patch", arguments: { file: "docs/readme.md" }, result: "patched docs/readme.md (added=1 deleted=0 replaced=0 lines=3)" },
    { kind: "tool", label: "workspace_patch", arguments: { file: "ignored.ts" }, result: "error: cannot patch" },
    { kind: "tool", label: "workspace_write_file", result: null },
    { kind: "tool", label: "workspace_write_file", denied: true, result: JSON.stringify({ path: "denied", bytes: 1, version: "hash" }) },
    { kind: "tool", label: "workspace_read_file", result: JSON.stringify({ path: "read-only", bytes: 1, version: "hash" }) },
    { kind: "tool", label: "shell", result: "patched unknown (added=1" },
  ]), ["docs/readme.md", "src/a.ts"]);
});

test("rejects untrusted and ambiguous paths or malformed results", () => {
  const result = (path) => JSON.stringify({ path, bytes: 1, version: "hash" });
  deepStrictEqual(recordedFileChanges([
    { kind: "tool", label: "workspace_write_file", result: result("../secret") },
    { kind: "tool", label: "workspace_write_file", result: result("/absolute") },
    { kind: "tool", label: "workspace_write_file", result: result("C:\\absolute") },
    { kind: "tool", label: "workspace_write_file", result: result("line\nbreak") },
    { kind: "tool", label: "workspace_write_file", result: "{broken" },
    { kind: "tool", label: "workspace_patch", arguments: { file: "a" }, result: "patched b (added=1" },
    { kind: "progress", label: "workspace_write_file", result: result("not-a-tool") },
  ]), []);
});
