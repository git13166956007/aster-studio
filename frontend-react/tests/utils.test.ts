import { describe, it, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { formatElapsed } from "../src/utils/run-timing.ts";
import { parseToolEvent, pendingToolIndex } from "../src/utils/tool-events.ts";
import { groupWorkspaceConversations } from "../src/utils/workspace-conversations.ts";
import { completeToolStep, pendingAskUser, projectRunEvents } from "../src/components/chat/chat-types.ts";
import { loadQueue, saveQueue } from "../src/utils/message-queue.ts";
import {
  AUTH_REQUIRED_EVENT,
  AUTH_UPDATED_EVENT,
  authHeaders,
  clearAuthToken,
  getAuthToken,
  notifyAuthRequired,
  setAuthToken,
} from "../src/utils/auth.ts";

describe("formatElapsed", () => {
  it("formats sub-second durations", () => {
    assert.equal(formatElapsed(0), "0 秒");
    assert.equal(formatElapsed(450), "0.4 秒");
  });

  it("formats seconds, minutes, and hours", () => {
    assert.equal(formatElapsed(5200), "5 秒");
    assert.equal(formatElapsed(125000), "2 分 5 秒");
    assert.equal(formatElapsed(3665000), "1 小时 1 分 5 秒");
  });

  it("clamps negative values to zero", () => {
    assert.equal(formatElapsed(-500), "0 秒");
  });
});

describe("parseToolEvent", () => {
  it("parses structured v1 JSON payloads", () => {
    const parsed = parseToolEvent(
      JSON.stringify({
        version: 1,
        toolCallId: "call_123",
        name: "workspace_read_file",
        arguments: { path: "README.md" },
      }),
    );
    assert.deepEqual(parsed, {
      id: "call_123",
      name: "workspace_read_file",
      details: JSON.stringify({ path: "README.md" }),
    });
  });

  it("prefers result string when present in v1 payload", () => {
    const parsed = parseToolEvent(
      JSON.stringify({
        version: 1,
        toolCallId: "call_456",
        name: "time_now",
        result: "2026-12-26T00:00:00Z",
      }),
    );
    assert.equal(parsed.details, "2026-12-26T00:00:00Z");
    assert.equal(parsed.id, "call_456");
  });

  it("falls back to legacy space-delimited format", () => {
    assert.deepEqual(parseToolEvent("search_files foo bar"), {
      name: "search_files",
      details: "foo bar",
    });
    assert.deepEqual(parseToolEvent("time_now"), {
      name: "time_now",
      details: "",
    });
  });
});

describe("pendingToolIndex", () => {
  it("matches last pending tool by id or name", () => {
    const steps = [
      { id: "c1", kind: "tool", label: "read", result: "ok" },
      { id: "c2", kind: "tool", label: "read", result: null },
      { id: "c3", kind: "reasoning", label: "think", result: null },
    ];
    assert.equal(pendingToolIndex(steps, { id: "c2", name: "read" }), 1);
    assert.equal(pendingToolIndex(steps, { name: "read" }), 1);
    assert.equal(pendingToolIndex(steps, { id: "c1", name: "read" }), -1);
  });
});

describe("groupWorkspaceConversations", () => {
  it("groups conversations under matching workspaces and collects unassigned", () => {
    const workspaces = [
      { id: "ws-1", name: "Alpha" },
      { id: "ws-2", name: "Beta" },
    ] as any[];
    const conversations = [
      { id: "c1", title: "A", messageCount: 1, updatedAt: "", workspaceId: "ws-1" },
      { id: "c2", title: "B", messageCount: 2, updatedAt: "", workspaceId: "unknown" },
      { id: "c3", title: "C", messageCount: 3, updatedAt: "", workspaceId: null },
    ];
    const { groups, unassigned } = groupWorkspaceConversations(workspaces, conversations);
    assert.equal(groups.get("ws-1")?.length, 1);
    assert.equal(groups.get("ws-1")?.[0].id, "c1");
    assert.equal(groups.get("ws-2")?.length, 0);
    assert.deepEqual(unassigned.map((c) => c.id), ["c2", "c3"]);
  });
});

describe("auth utilities", () => {
  let events: string[] = [];
  let storage: Map<string, string>;

  beforeEach(() => {
    events = [];
    storage = new Map<string, string>();
    (globalThis as any).window = {
      localStorage: {
        getItem: (key: string) => storage.get(key) ?? null,
        setItem: (key: string, value: string) => {
          storage.set(key, value);
        },
        removeItem: (key: string) => {
          storage.delete(key);
        },
      },
      dispatchEvent: (event: Event) => {
        events.push(event.type);
        return true;
      },
    };
  });

  it("stores, trims, reads, and clears bearer token", () => {
    assert.equal(getAuthToken(), "");
    assert.deepEqual(authHeaders(), {});

    setAuthToken("  secret-token-123  ");
    assert.equal(getAuthToken(), "secret-token-123");
    assert.deepEqual(authHeaders(), { Authorization: "Bearer secret-token-123" });
    assert.ok(events.includes(AUTH_UPDATED_EVENT));

    clearAuthToken();
    assert.equal(getAuthToken(), "");
    assert.deepEqual(authHeaders(), {});
  });

  it("dispatches auth required event", () => {
    notifyAuthRequired();
    assert.ok(events.includes(AUTH_REQUIRED_EVENT));
  });
});

describe("chat helpers", () => {
  it("completes the latest pending matching tool step", () => {
    const steps = [
      { id: "1", kind: "tool" as const, label: "read_file", result: "old" },
      { id: "2", kind: "tool" as const, label: "read_file", result: null },
      { id: "3", kind: "progress" as const, label: "note", description: "hi" },
    ];
    const updated = completeToolStep(steps, { name: "read_file", result: "new" });
    assert.equal(updated[0].result, "old");
    assert.equal(updated[1].result, "new");
    assert.equal(typeof updated[1].completedAt, "number");
  });

  it("projects run events into reasoning, tool calls, and final answer", () => {
    const msg = projectRunEvents([
      { id: 1, type: "reasoning_delta", payload: "thinking...", createdAt: "2026-12-26T00:00:00Z" },
      { id: 2, type: "tool_call", payload: JSON.stringify({ version: 1, toolCallId: "t1", name: "time_now", arguments: {} }), createdAt: "2026-12-26T00:00:01Z" },
      { id: 3, type: "tool_result", payload: JSON.stringify({ version: 1, toolCallId: "t1", name: "time_now", result: "12:00" }), createdAt: "2026-12-26T00:00:02Z" },
      { id: 4, type: "model_delta", payload: "Final answer" },
      { id: 5, type: "run_completed", payload: "Final answer" },
    ] as any[], "m-1");

    assert.equal(msg.id, "m-1");
    assert.equal(msg.content, "Final answer");
    assert.equal(msg.steps?.length, 2);
    assert.equal(msg.steps?.[0].kind, "reasoning");
    assert.equal(msg.steps?.[1].kind, "tool");
    assert.equal(msg.steps?.[1].result, "12:00");
  });

  it("extracts pending ask_user prompt from tool results", () => {
    const prompt = pendingAskUser([
      {
        id: "a1",
        kind: "tool",
        label: "ask_user",
        result: JSON.stringify({
          type: "ask_user",
          question: "选择部署方式？",
          options: ["Docker", "本地进程"],
          multiSelect: false,
          recommended: "Docker",
        }),
      },
    ]);
    assert.deepEqual(prompt, {
      question: "选择部署方式？",
      options: ["Docker", "本地进程"],
      multiSelect: false,
      recommended: "Docker",
    });
    assert.equal(pendingAskUser([]), null);
  });
});

describe("message queue persistence", () => {
  let storage: Map<string, string>;

  beforeEach(() => {
    storage = new Map<string, string>();
    (globalThis as any).window = {
      localStorage: {
        getItem: (key: string) => storage.get(key) ?? null,
        setItem: (key: string, value: string) => { storage.set(key, value); },
        removeItem: (key: string) => { storage.delete(key); },
      },
    };
  });

  it("persists and clears queued messages per conversation", () => {
    assert.deepEqual(loadQueue("conv-1"), []);
    saveQueue("conv-1", ["first", "second"]);
    saveQueue("conv-2", ["other"]);
    assert.deepEqual(loadQueue("conv-1"), ["first", "second"]);
    assert.deepEqual(loadQueue("conv-2"), ["other"]);
    saveQueue("conv-1", []);
    assert.deepEqual(loadQueue("conv-1"), []);
    assert.deepEqual(loadQueue("conv-2"), ["other"]);
  });
});
