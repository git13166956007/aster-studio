/** Preparing an old message never rewrites history or silently replaces a different draft. */
export function prepareMessageDraft(text: string, currentDraft: string, originalAttachmentCount: number, draftAttachmentCount: number) {
  const originalAttachments = originalAttachmentCount > 0 ? "原消息的附件不会自动带入。" : "";
  const draftAttachments = draftAttachmentCount > 0 ? "输入框现有的附件会随新消息发送。" : "";
  return {
    requiresConfirmation: Boolean(currentDraft.trim() && currentDraft !== text),
    notice: `文本已放入输入框，发送后会作为新消息。${originalAttachments}${draftAttachments}`,
  };
}
