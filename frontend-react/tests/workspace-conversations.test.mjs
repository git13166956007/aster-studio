import { test } from "node:test";
import { deepEqual } from "node:assert/strict";
import { groupWorkspaceConversations } from "../src/utils/workspace-conversations.ts";

test("groups conversations by workspace without dropping legacy or unavailable entries", () => {
  const workspaces = [{ id: "one", name: "One" }, { id: "two", name: "Two" }];
  const conversations = [
    { id: "a", workspaceId: "two" }, { id: "b", workspaceId: "one" },
    { id: "c", workspaceId: "two" }, { id: "d", workspaceId: null }, { id: "e", workspaceId: "missing" },
  ];
  const result = groupWorkspaceConversations(workspaces, conversations);
  deepEqual(result.groups.get("one").map((item) => item.id), ["b"]);
  deepEqual(result.groups.get("two").map((item) => item.id), ["a", "c"]);
  deepEqual(result.unassigned.map((item) => item.id), ["d", "e"]);
});
