import { test, afterEach } from "node:test";
import { equal, rejects } from "node:assert/strict";
import { api, HttpResponseError } from "../src/utils/api.ts";

const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; });

test("reports an outdated backend when creating a conversation returns 405", async () => {
  globalThis.fetch = async (url, init) => {
    equal(url, "/api/v1/conversations");
    equal(JSON.parse(init.body).workspaceId, "workspace-a");
    return new Response(JSON.stringify({ error: "Method Not Allowed" }), { status: 405 });
  };
  await rejects(() => api.createConversation("workspace-a"), (error) =>
    error instanceof HttpResponseError && error.status === 405 && /重启后端/.test(error.message));
});

test("propagates other errors without suggesting a restart", async () => {
  globalThis.fetch = async () => new Response(JSON.stringify({ error: "禁止访问" }), { status: 403 });
  await rejects(() => api.createConversation("workspace-a"), (error) =>
    error instanceof HttpResponseError && error.status === 403 && error.message === "禁止访问");
});
