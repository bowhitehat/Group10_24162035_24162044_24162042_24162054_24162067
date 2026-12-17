import { SpaceChanges, publishSpaceChanges } from '../services/space-changes.js';
import { hydrateJoinRequest } from '../services/space-join-state.js';

export class MemorySpaceRepository {
  constructor(users) {
    this.users = users;
    this.changes = new SpaceChanges();
    this.publishChange = null;
    this.data = { joinPolicies: [], joinRequests: [], nextJoinRequestId: 1, templates: [], nextTemplateId: 1, categories: [], nextCategoryId: 1, spaces: [], roles: [], channels: [], members: [], conversationMembers: [], auditLogs: [], invites: [], memberInvitations: [], nextMemberInvitationId: 1, nextInviteId: 1, nextAuditId: 1, nextRoleId: 1 };
    this.pending = Promise.resolve();
  }

  transaction(action) {
    const committed = this.pending.then(async () => {
      const tx = new MemorySpaceRepository(this.users);
      tx.data = structuredClone(this.data);
      const result = await action(tx);
      this.data = tx.data;
      return { result, changes: tx.changes };
    });
    // Finish the serialization slot before notifying: publishing may itself read in a transaction.
    this.pending = committed.then(() => {}, () => {});
    return committed.then(async ({ result, changes }) => {
      await publishSpaceChanges(this.publishChange, changes);
      return result;
    });
  }

  realtimeMemberIds(spaceId) {
    return this.data.members.filter((member) => member.spaceId === spaceId).map((member) => member.userId);
  }

  async realtimeSessionActive(userId, sessionId) {
    const session = await this.users.findSessionById(sessionId);
    const user = await this.users.findUserById(userId);
    return Boolean(user?.accountStatus === 'ACTIVE' && session?.userId === userId && !session.revokedAt
      && Date.parse(session.expiresAt) > Date.now());
  }

  getJoinPolicy(spaceId) {
    const row = this.data.joinPolicies.find((item) => item.spaceId === spaceId);
    if (!row) return { enabled: false, version: 0, questions: [] };
    const { spaceId: _id, ...policy } = row;
    return structuredClone(policy);
  }

  setJoinPolicy(spaceId, input) {
    this.data.joinPolicies = this.data.joinPolicies.filter((item) => item.spaceId !== spaceId);
    this.data.joinPolicies.push({ spaceId, ...structuredClone(input) });
  }

  async joinRequestRow(row) {
    if (!row) return null;
    const space = this.data.spaces.find((item) => item.id === row.spaceId);
    const user = await this.users.findUserById(row.applicantId);
    const reviewer = row.reviewerId ? await this.users.findUserById(row.reviewerId) : null;
    const invite = this.data.invites.find((item) => item.id === row.inviteId);
    return hydrateJoinRequest({ ...structuredClone(row), spaceName: space.name, archived: Boolean(space.archived),
      displayName: user.displayName, username: user.username, reviewerName: reviewer?.displayName ?? null,
      inviteExists: Boolean(invite), revokedAt: invite?.revokedAt, inviteExpiresAt: invite?.expiresAt,
      inviteUses: invite?.uses, inviteMaxUses: invite?.maxUses,
      joined: !space.archived && this.data.members.some((item) => item.spaceId === row.spaceId && item.userId === row.applicantId) });
  }

  findJoinRequest(id, _forUpdate = false, spaceId = null) {
    return this.joinRequestRow(this.data.joinRequests.find((row) => row.id === id && (spaceId == null || row.spaceId === spaceId)));
  }

  findLatestJoinRequest(spaceId, applicantId, pendingOnly = false) {
    return this.joinRequestRow(this.data.joinRequests.filter((row) => row.spaceId === spaceId
      && row.applicantId === applicantId && (!pendingOnly || row.status === 'PENDING')).at(-1));
  }

  async createJoinRequest(spaceId, applicantId, input) {
    const row = { id: this.data.nextJoinRequestId++, spaceId, applicantId, ...structuredClone(input),
      status: 'PENDING', reviewerId: null, reviewNote: '', createdAt: new Date().toISOString(), resolvedAt: null };
    this.data.joinRequests.push(row);
    return this.joinRequestRow(row);
  }

  resolveJoinRequest(id, status, reviewerId = null, reviewNote = '') {
    const row = this.data.joinRequests.find((item) => item.id === id && item.status === 'PENDING');
    if (row) Object.assign(row, { status, reviewerId, reviewNote, resolvedAt: new Date().toISOString() });
  }

  completePendingJoinRequests(spaceId, applicantId) {
    for (const row of this.data.joinRequests.filter((item) => item.spaceId === spaceId
      && item.applicantId === applicantId && item.status === 'PENDING')) this.resolveJoinRequest(row.id, 'SUPERSEDED');
  }

  async listJoinRequests({ spaceId = null, applicantId = null, status = 'ALL', before = null } = {}) {
    const rows = await Promise.all(this.data.joinRequests.filter((row) =>
      (spaceId == null || row.spaceId === spaceId) && (applicantId == null || row.applicantId === applicantId)
      && (before == null || row.id < before)).slice().reverse().map((row) => this.joinRequestRow(row)));
    const matches = rows.filter((row) => status === 'ALL' || row.status === status);
    return { items: matches.slice(0, 50), nextBefore: matches.length > 50 ? matches[49].id : null };
  }

  async pendingJoinRequestCount(spaceId) {
    let count = 0;
    for (const row of this.data.joinRequests.filter((item) => item.spaceId === spaceId && item.status === 'PENDING'))
      if ((await this.joinRequestRow(row)).status === 'PENDING') count++;
    return count;
  }

  lockTemplateOwner(_userId) { /* Transactions are serialized in memory. */ }

  listTemplates(userId) {
    return this.data.templates.filter((row) => row.ownerId === userId).slice().reverse()
      .map(({ ownerId: _owner, configuration, ...row }) => ({ ...row,
        categoryCount: configuration.categories.length, channelCount: configuration.channels.length,
        roleCount: configuration.roles.length }));
  }

  findTemplate(userId, id) {
    const row = this.data.templates.find((item) => item.id === id && item.ownerId === userId);
    return row ? structuredClone(row) : null;
  }

  createTemplate(userId, input) {
    const row = { id: this.data.nextTemplateId++, ownerId: userId,
      ...structuredClone(input), createdAt: new Date().toISOString() };
    this.data.templates.push(row);
    return row;
  }

  deleteTemplate(userId, id) {
    this.data.templates = this.data.templates.filter((row) => row.id !== id || row.ownerId !== userId);
  }

  async appendAudit(spaceId, actorId, action, targetId, summary, details) {
    this.changes.audit(spaceId, actorId, action, targetId, details);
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

  async inviteFriendIds(userId, targetId = null) {
    const friends = targetId == null ? await this.users.listFriends(userId) : [await this.users.findUserById(targetId)];
    const result = [];
    const actor = await this.users.findUserById(userId);
    if (actor?.accountStatus !== 'ACTIVE') return result;
    for (const friend of friends) {
      if (friend?.accountStatus === 'ACTIVE' && await this.users.areFriends(userId, friend.id)
          && !await this.users.areBlocked(userId, friend.id)) result.push(friend.id);
    }
    return result;
  }

  pendingMemberRecipientIds(spaceId) {
    return this.data.memberInvitations.filter((row) => row.spaceId === spaceId
      && row.status === 'PENDING' && Date.parse(row.expiresAt) > Date.now()).map((row) => row.recipientId);
  }

  findPendingMemberInvitation(spaceId, recipientId) {
    return this.data.memberInvitations.find((row) => row.spaceId === spaceId && row.recipientId === recipientId
      && row.status === 'PENDING' && Date.parse(row.expiresAt) > Date.now());
  }

  createMemberInvitation(spaceId, inviterId, recipientId, expiresAt) {
    const item = { id: this.data.nextMemberInvitationId++, spaceId, inviterId, recipientId, expiresAt,
      status: 'PENDING', createdAt: new Date().toISOString(), respondedAt: null };
    this.data.memberInvitations.push(item);
    return { ...item };
  }

  findMemberInvitation(id) {
    const item = this.data.memberInvitations.find((row) => row.id === id);
    return item ? { ...item } : null;
  }

  async listMemberInvitations({ spaceId = null, recipientId = null, before = null, pendingOnly = false }) {
    const rows = this.data.memberInvitations.filter((row) => this.findSpaceForUpdate(row.spaceId)
      && (spaceId == null || row.spaceId === spaceId) && (recipientId == null || row.recipientId === recipientId)
      && (before == null || row.id < before)
      && (!pendingOnly || (row.status === 'PENDING' && Date.parse(row.expiresAt) > Date.now())))
      .sort((left, right) => right.id - left.id);
    const items = await Promise.all(rows.slice(0, 50).map(async (row) => {
      const space = this.findSpaceForUpdate(row.spaceId);
      const sender = await this.users.findUserById(row.inviterId);
      const recipient = await this.users.findUserById(row.recipientId);
      return { ...row, spaceName: space.name, spaceDescription: space.description,
        inviterName: sender?.displayName ?? 'Thành viên UniSpace',
        recipientName: recipient?.displayName, recipientUsername: recipient?.username,
        status: row.status === 'PENDING' && Date.parse(row.expiresAt) <= Date.now() ? 'EXPIRED' : row.status };
    }));
    return { items, nextBefore: rows.length > 50 ? items.at(-1).id : null };
  }

  resolveMemberInvitation(id, status) {
    const item = this.data.memberInvitations.find((row) => row.id === id && row.status === 'PENDING');
    if (item) Object.assign(item, { status, respondedAt: new Date().toISOString() });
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
    const space = { id: this.data.spaces.length + 1, ownerId, name, description, visibility: 'INVITE_ONLY', iconUrl: null };
    this.data.spaces.push(space);
    this.changes.record(space.id);
    return space;
  }

  setSpaceIcon(spaceId, iconUrl) {
    this.findSpaceForUpdate(spaceId).iconUrl = iconUrl;
  }

  setOwner(spaceId, ownerId) {
    this.findSpaceForUpdate(spaceId).ownerId = ownerId;
  }

  updateSpace(spaceId, input) {
    Object.assign(this.findSpaceForUpdate(spaceId), input);
  }

  listRoles(spaceId) {
    return this.data.roles.filter((role) => role.spaceId === spaceId)
      .sort((left, right) => right.position - left.position || left.id - right.id)
      .map(({ spaceId: _spaceId, ...role }) => role);
  }

  createRole(spaceId, input) {
    const role = { id: this.data.nextRoleId++, colorHex: null, ...input };
    this.data.roles.push({ spaceId, ...role });
    return role;
  }

  updateRole(spaceId, roleId, input) {
    const role = this.data.roles.find((item) => item.spaceId === spaceId && item.id === roleId);
    Object.assign(role, input);
  }

  updateRolePosition(spaceId, roleId, position) {
    const role = this.data.roles.find((item) => item.spaceId === spaceId && item.id === roleId);
    role.position = position;
  }

  replaceRoleMembers(spaceId, roleId, replacementRoleId) {
    for (const member of this.data.members.filter((item) => item.spaceId === spaceId && item.roleId === roleId)) {
      member.roleId = replacementRoleId;
    }
  }

  deleteRole(spaceId, roleId) {
    this.data.roles = this.data.roles.filter((role) => role.spaceId !== spaceId || role.id !== roleId);
    for (const channel of this.data.channels.filter((ch) => ch.spaceId === spaceId)) {
      channel.rules = (channel.rules ?? []).filter((r) => r.subjectType !== 'ROLE' || r.subjectId !== roleId);
    }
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
    this.changes.record(spaceId, { access: [userId] });
    this.removeMember(spaceId, userId);
    this.data.members.push({ spaceId, userId, roleId });
  }

  removeMember(spaceId, userId) {
    this.changes.record(spaceId, { access: [userId] });
    this.data.members = this.data.members.filter((member) => member.spaceId !== spaceId || member.userId !== userId);
  }

  listCategories(spaceId) {
    return this.data.categories.filter((item) => item.spaceId === spaceId)
      .sort((a, b) => a.position - b.position || a.id - b.id)
      .map(({ spaceId: _spaceId, ...item }) => ({ ...item }));
  }

  createCategory(spaceId, input) {
    const item = { id: this.data.nextCategoryId++, ...input };
    this.data.categories.push({ spaceId, ...item });
    return item;
  }

  renameCategory(spaceId, categoryId, name) {
    this.data.categories.find((item) => item.spaceId === spaceId && item.id === categoryId).name = name;
  }

  deleteCategory(spaceId, categoryId) {
    this.data.categories = this.data.categories.filter((item) => item.spaceId !== spaceId || item.id !== categoryId);
    for (const channel of this.data.channels) {
      if (channel.spaceId === spaceId && channel.categoryId === categoryId) channel.categoryId = null;
    }
  }

  setCategoryPosition(spaceId, categoryId, position) {
    this.data.categories.find((item) => item.spaceId === spaceId && item.id === categoryId).position = position;
  }

  setChannelCategory(spaceId, channelId, categoryId, position) {
    Object.assign(this.data.channels.find((item) => item.spaceId === spaceId && item.id === channelId), { categoryId, position });
  }

  setChannelPosition(spaceId, channelId, position) {
    this.data.channels.find((item) => item.spaceId === spaceId && item.id === channelId).position = position;
  }

  listChannels(spaceId, { includeArchived = false } = {}) {
    return this.data.channels.filter((channel) => channel.spaceId === spaceId && (includeArchived || !channel.archived))
      .sort((a, b) => (a.position ?? 0) - (b.position ?? 0) || a.id - b.id);
  }

  listArchivedChannels(spaceId) {
    return this.data.channels.filter((channel) => channel.spaceId === spaceId && channel.archived
      && ['TEXT', 'ANNOUNCEMENT'].includes(channel.type) && channel.conversationId != null);
  }

  createChannel(spaceId, _userId, { name, description, type = 'TEXT' }) {
    const id = this.data.channels.length + 1;
    const channel = { id, spaceId, conversationId: id, name, description, type, categoryId: null, position: 0, isPrivate: false, defaultAccess: 'WRITE', rules: [] };
    this.data.channels.push(channel);
    return channel;
  }

  setChannelAccess(channelId, input) {
    Object.assign(this.data.channels.find((channel) => channel.id === channelId), structuredClone(input));
  }

  removeConversationMember(conversationId, userId) {
    const before = this.data.conversationMembers.length;
    this.data.conversationMembers = this.data.conversationMembers.filter(
      (member) => member.conversationId !== conversationId || member.userId !== userId);
    return this.data.conversationMembers.length < before;
  }

  clearChannelUserRules(spaceId, userId) {
    for (const channel of this.data.channels.filter((ch) => ch.spaceId === spaceId)) {
      channel.rules = (channel.rules ?? []).filter((r) => r.subjectType !== 'USER' || r.subjectId !== userId);
    }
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
