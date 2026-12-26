import { test, afterEach } from "node:test";
import { deepEqual, equal, rejects } from "node:assert/strict";
import { api, HttpResponseError, StreamInterruptedError } from "../src/utils/api.ts";

const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; });

test("retry reconnects with the same request ID if the connection drops before ready", async () => {
  const requests = [];
  globalThis.fetch = async (url, init) => {
    requests.push({ url, body: init.body });
    if (requests.length === 1) throw new TypeError("network error");
    return new Response('event: ready\ndata: {"conversationId":"branch","runId":"run"}\n\nevent: done\ndata: {"answer":"new"}\n\n');
  };
  const events = [];
  await api.retryStream("original", "question", { requestId: "request" }, (event, data) => events.push([event, data]));
  equal(requests.length, 2);
  equal(requests[0].body, requests[1].body);
  deepEqual(events.map(([event]) => event), ["ready", "done"]);
});

test("retry does not issue a second POST after ready and reports an interrupted run", async () => {
  let requests = 0;
  globalThis.fetch = async () => {
    requests += 1;
    return new Response('event: ready\ndata: {"conversationId":"branch","runId":"run"}\n\n');
  };
  await rejects(() => api.retryStream("original", "question", { requestId: "request" }, () => {}), StreamInterruptedError);
  equal(requests, 1);
});

test("an application error event is not mistaken for a dropped connection", async () => {
  globalThis.fetch = async () => new Response('event: error\ndata: {"message":"model failed"}\n\n');
  await rejects(() => api.retryStream("original", "question", {}, (event, data) => {
    if (event === "error") throw new Error(data.message);
  }), /model failed/);
});

test("retry surfaces the server's actionable attachment error", async () => {
  globalThis.fetch = async () => new Response(JSON.stringify({ error: "暂不支持附件历史" }), { status: 400 });
  await rejects(() => api.retryStream("original", "question", {}, () => {}), (error) =>
    error instanceof HttpResponseError && error.message === "暂不支持附件历史");
});
