export class MemorySpaceRepository {
  constructor(users) {
    this.users = users;
    this.data = { spaces: [], roles: [], channels: [], members: [], conversationMembers: [], auditLogs: [], invites: [], nextInviteId: 1, nextAuditId: 1, nextRoleId: 1 };
    this.pending = Promise.resolve();
  }

  transaction(action) {
    const pending = this.pending.then(async () => {
      const tx = new MemorySpaceRepository(this.users);
      tx.data = structuredClone(this.data);
      const result = await action(tx);
      this.data = tx.data;
      return result;
    });
    this.pending = pending.catch(() => {});
    return pending;
  }

  async appendAudit(spaceId, actorId, action, targetId, summary, details) {
    const actor = await this.users.findUserById(actorId);
    this.data.auditLogs.push({
      id: this.data.nextAuditId++, spaceId, actorId, actorName: actor.displayName,
      actorUsername: actor.username, action, targetId, summary,
      details: structuredClone(details), createdAt: new Date().toISOString(),
    });
  }

  listAudit(spaceId, { before, limit }) {
    const rows = this.data.auditLogs.filter((row) => row.spaceId === spaceId && (!before || row.id < before))
      .sort((left, right) => right.id - left.id);
    const items = rows.slice(0, limit).map(({ spaceId: _spaceId, ...row }) => row);
    return { items, nextBefore: rows.length > limit ? items.at(-1).id : null };
  }

  createInvite(spaceId, userId, { tokenHash, expiresAt, maxUses }) {
    const invite = { id: this.data.nextInviteId++, spaceId, createdBy: userId,
      tokenHash, expiresAt, maxUses, uses: 0, revokedAt: null };
    this.data.invites.push(invite);
    const { tokenHash: _hash, ...metadata } = invite;
    return metadata;
  }

  findInvite(tokenHash) {
    const invite = this.data.invites.find((row) => row.tokenHash === tokenHash);
    if (!invite) return null;
    const { tokenHash: _hash, ...metadata } = invite;
    return metadata;
  }

  findInviteById(spaceId, inviteId) {
    return this.data.invites.find((row) => row.spaceId === spaceId && row.id === inviteId);
  }

  listInvites(spaceId, before) {
    return this.data.invites.filter((row) => row.spaceId === spaceId && (!before || row.id < before)).slice(-50).reverse()
      .map(({ tokenHash: _hash, ...row }) => row);
  }

  revokeInvite(spaceId, inviteId) {
    this.data.invites.find((row) => row.spaceId === spaceId && row.id === inviteId).revokedAt = new Date().toISOString();
  }

  consumeInvite(inviteId) {
    this.data.invites.find((row) => row.id === inviteId).uses++;
  }

  async findJoiningUser(userId) {
    const user = await this.users.findUserById(userId);
    return user?.accountStatus === 'ACTIVE' ? user : null;
  }

  list(userId) {
    const joined = new Set(this.data.members.filter((member) => member.userId === userId)
      .map((member) => member.spaceId));
    return this.data.spaces.filter((space) => !space.archived && joined.has(space.id)).reverse();
  }

  findSpaceForUpdate(spaceId) {
    return this.data.spaces.find((space) => space.id === spaceId && !space.archived);
  }

  async findActiveUser(username) {
    const user = await this.users.findUserByUsername(username);
    return user?.accountStatus === 'ACTIVE' ? user : null;
  }

  createSpace(ownerId, { name, description }) {
    const space = { id: this.data.spaces.length + 1, ownerId, name, description, visibility: 'INVITE_ONLY' };
    this.data.spaces.push(space);
    return space;
  }

  setOwner(spaceId, ownerId) {
    this.findSpaceForUpdate(spaceId).ownerId = ownerId;
  }

  updateSpace(spaceId, input) {
    Object.assign(this.findSpaceForUpdate(spaceId), input);
  }

  listRoles(spaceId) {
    return this.data.roles.filter((role) => role.spaceId === spaceId)
      .sort((left, right) => right.position - left.position)
      .map(({ spaceId: _spaceId, ...role }) => role);
  }

  createRole(spaceId, input) {
    const role = { id: this.data.nextRoleId++, ...input };
    this.data.roles.push({ spaceId, ...role });
    return role;
  }

  updateRole(spaceId, roleId, input) {
    const role = this.data.roles.find((item) => item.spaceId === spaceId && item.id === roleId);
    Object.assign(role, input);
  }

  replaceRoleMembers(spaceId, roleId, replacementRoleId) {
    for (const member of this.data.members.filter((item) => item.spaceId === spaceId && item.roleId === roleId)) {
      member.roleId = replacementRoleId;
    }
  }

  deleteRole(spaceId, roleId) {
    this.data.roles = this.data.roles.filter((role) => role.spaceId !== spaceId || role.id !== roleId);
  }

  async listMembers(spaceId) {
    const roles = this.listRoles(spaceId);
    const members = this.data.members.filter((member) => member.spaceId === spaceId);
    return Promise.all(members.map(async ({ userId, roleId }) => {
      const { username, displayName } = await this.users.findUserById(userId);
      const role = roles.find((candidate) => candidate.id === roleId) ?? null;
      return { userId, username, displayName, role };
    }));
  }

  setMember(spaceId, userId, roleId) {
    this.removeMember(spaceId, userId);
    this.data.members.push({ spaceId, userId, roleId });
  }

  removeMember(spaceId, userId) {
    this.data.members = this.data.members.filter((member) => member.spaceId !== spaceId || member.userId !== userId);
  }

  listChannels(spaceId, { includeArchived = false } = {}) {
    return this.data.channels.filter((channel) => channel.spaceId === spaceId && (includeArchived || !channel.archived));
  }

  listArchivedChannels(spaceId) {
    return this.data.channels.filter((channel) => channel.spaceId === spaceId && channel.archived
      && !channel.isPrivate && ['TEXT', 'ANNOUNCEMENT'].includes(channel.type) && channel.conversationId != null);
  }

  createChannel(spaceId, _userId, { name, description }) {
    const id = this.data.channels.length + 1;
    const channel = { id, spaceId, conversationId: id, name, description, type: 'TEXT' };
    this.data.channels.push(channel);
    return channel;
  }

  updateChannel(channel, input) {
    Object.assign(channel, input);
  }

  archiveChannel(channel) {
    channel.archived = true;
    this.data.conversationMembers = this.data.conversationMembers.filter(
      (member) => member.conversationId !== channel.conversationId,
    );
  }

  restoreChannel(channel) {
    channel.archived = false;
  }

  setConversationMember(conversationId, userId, role) {
    this.data.conversationMembers = this.data.conversationMembers.filter(
      (member) => member.conversationId !== conversationId || member.userId !== userId,
    );
    this.data.conversationMembers.push({ conversationId, userId, role });
  }

  removeChannelMemberships(spaceId, userId) {
    const conversations = new Set(this.listChannels(spaceId).map((channel) => channel.conversationId));
    this.data.conversationMembers = this.data.conversationMembers.filter(
      (member) => member.userId !== userId || !conversations.has(member.conversationId),
    );
  }

  archiveSpace(spaceId) {
    this.findSpaceForUpdate(spaceId).archived = true;
    const conversations = new Set(this.listChannels(spaceId).map((channel) => channel.conversationId));
    this.data.conversationMembers = this.data.conversationMembers.filter(
      (member) => !conversations.has(member.conversationId),
    );
  }
}
