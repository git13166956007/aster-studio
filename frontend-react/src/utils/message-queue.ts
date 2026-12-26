const QUEUE_PREFIX = "aster_chat_queue:";

function queueKey(conversationId?: string | null): string {
  return `${QUEUE_PREFIX}${conversationId && conversationId.trim() ? conversationId.trim() : "__new__"}`;
}

export function loadQueue(conversationId?: string | null): string[] {
  try {
    const raw = window.localStorage.getItem(queueKey(conversationId));
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((item): item is string => typeof item === "string" && item.trim().length > 0);
  } catch {
    return [];
  }
}

export function saveQueue(conversationId: string | null | undefined, items: string[]): void {
  try {
    const key = queueKey(conversationId);
    if (!items.length) {
      window.localStorage.removeItem(key);
      return;
    }
    window.localStorage.setItem(key, JSON.stringify(items));
  } catch {
    // Ignore storage quota or private-mode errors.
  }
}
