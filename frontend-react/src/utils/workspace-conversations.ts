import type { ConversationSummary, WorkspaceSummary } from "./api";

export function groupWorkspaceConversations(workspaces: WorkspaceSummary[], conversations: ConversationSummary[]) {
  const groups = new Map(workspaces.map((workspace) => [workspace.id, [] as ConversationSummary[]]));
  const unassigned: ConversationSummary[] = [];
  for (const conversation of conversations) {
    const group = conversation.workspaceId ? groups.get(conversation.workspaceId) : undefined;
    if (group) group.push(conversation);
    else unassigned.push(conversation);
  }
  return { groups, unassigned };
}
