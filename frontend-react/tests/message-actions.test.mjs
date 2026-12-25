import { test } from "node:test";
import { equal, match, doesNotMatch } from "node:assert/strict";
import { prepareMessageDraft } from "../src/utils/message-actions.ts";

test("preparing a message requires approval before replacing a different nonempty draft", () => {
  equal(prepareMessageDraft("question", "", 0, 0).requiresConfirmation, false);
  equal(prepareMessageDraft("question", "question", 0, 0).requiresConfirmation, false);
  equal(prepareMessageDraft("question", "unfinished draft", 0, 0).requiresConfirmation, true);
});

test("attachment and new-message semantics are explicitly disclosed", () => {
  const withAttachments = prepareMessageDraft("question", "", 1, 2).notice;
  match(withAttachments, /作为新消息/);
  match(withAttachments, /原消息的附件不会自动带入/);
  match(withAttachments, /现有的附件会随新消息发送/);
  doesNotMatch(prepareMessageDraft("question", "", 0, 0).notice, /附件/);
});
