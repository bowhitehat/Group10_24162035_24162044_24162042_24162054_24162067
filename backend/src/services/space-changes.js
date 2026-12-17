// Collect only invalidations inside a transaction. No names, permissions, answers or invite tokens.
export class SpaceChanges {
  constructor() { this.items = new Map(); }
  record(spaceId, { direct = [], access = [], chatAccess = false } = {}) {
    if (!Number.isSafeInteger(spaceId) || spaceId <= 0) return;
    const item = this.items.get(spaceId) ?? { spaceId, direct: new Set(), access: new Set(), chatAccess: false };
    item.chatAccess ||= chatAccess;
    for (const id of direct) if (Number.isSafeInteger(id) && id > 0) item.direct.add(id);
    for (const id of access) if (Number.isSafeInteger(id) && id > 0) item.access.add(id);
    this.items.set(spaceId, item);
  }
  audit(spaceId, actorId, action, targetId, details) {
    const direct = [actorId, details?.applicantId, details?.recipientId, details?.inviterId];
    if (action.startsWith('MEMBER_INVITATION_')) direct.push(targetId);
    this.record(spaceId, { direct });
  }
}

export async function publishSpaceChanges(publish, changes) {
  if (!publish) return;
  for (const change of changes.items.values()) {
    try {
      await publish({ spaceId: change.spaceId, direct: [...change.direct], access: [...change.access], chatAccess: change.chatAccess });
    } catch {
      // A committed write must not be reported as failed when its notification cannot be delivered.
      console.warn('Could not publish UniSpace invalidation');
    }
  }
}
