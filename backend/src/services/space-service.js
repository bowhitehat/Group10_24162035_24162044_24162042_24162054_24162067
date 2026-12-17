import { SpaceJoinService } from './space-join-service.js';
import { publicJoinRequest } from './space-join-state.js';
import { SpaceTemplateService } from './space-template-service.js';
import { SpaceCategoryService, nextChannelPosition } from './space-category-service.js';
import { channelAccess } from './channel-access.js';
import { createHash, randomBytes } from 'node:crypto';
import { assert, ApiError } from '../utils/api-error.js';
import { rolePermissions, canManageMember, canAssignRole, memberCapabilities } from './space-role-policy.js';

const defaultRoles = [
  { name: 'Owner', position: 100, permissions: { manageChannels: true, manageMembers: true, manageRoles: true } },
  { name: 'Admin', position: 50, permissions: { manageChannels: true, manageMembers: true, manageRoles: true } },
  { name: 'Member', position: 0, permissions: { manageChannels: false, manageMembers: false, manageRoles: false } },
];

function isSystemRole(role) {
  return role.isDefault || defaultRoles.some((system) => system.name.toLowerCase() === role.name.toLowerCase());
}

function requireCustomRole(roles, roleId) {
  const role = roles.find((item) => item.id === roleId);
  assert(role, 404, 'ROLE_NOT_FOUND', 'Không tìm thấy vai trò trong UniSpace này');
  assert(!isSystemRole(role), 403, 'SYSTEM_ROLE_PROTECTED', 'Vai trò Owner, Admin và Member được hệ thống quản lý');
  return role;
}

function conversationRole(space, member) {
  if (member.userId === space.ownerId) return 'OWNER';
  return member.role?.permissions.manageChannels ? 'ADMIN' : 'MEMBER';
}

function requirePermission(access, permission) {
  assert(access.isOwner || access.role?.permissions[permission], 403, 'SPACE_FORBIDDEN',
    'Bạn không có quyền thực hiện thao tác này');
}

export class SpaceService {
  constructor(spaces, friendService = null, iconStore = null) {
    this.spaces = spaces;
    this.categories = new SpaceCategoryService(this);
    this.templates = new SpaceTemplateService(this);
    this.joinRequests = new SpaceJoinService(this);
    this.friendService = friendService;
    this.iconStore = iconStore;
  }

  list(userId) {
    return this.spaces.list(userId);
  }

  create(userId, input) {
    return this.spaces.transaction(async (tx) => {
      const { space } = await this.createBase(tx, userId, input);
      await this.addChannel(tx, space, userId, { name: 'chung', description: 'Kênh trò chuyện chung' });
      return space;
    });
  }

  async createBase(tx, userId, input) {
    const space = await tx.createSpace(userId, input);
    const roles = [];
    for (const role of defaultRoles) {
      roles.push(await tx.createRole(space.id, { ...role, isDefault: role.name === 'Member' }));
    }
    await tx.setMember(space.id, userId, roles[0].id);
    return { space, roles };
  }

  async inSpace(spaceId, userId, action) {
    const revoked = new Map();
    const result = await this.spaces.transaction(async (tx) => {
      const space = await tx.findSpaceForUpdate(spaceId);
      assert(space, 404, 'SPACE_NOT_FOUND', 'Không tìm thấy UniSpace');
      const members = await tx.listMembers(spaceId);
      const member = members.find((item) => item.userId === userId);
      assert(member, 404, 'SPACE_NOT_FOUND', 'Không tìm thấy UniSpace');
      const access = { isOwner: space.ownerId === userId, role: member.role };
      return action(tx, space, access, members, revoked);
    });
    for (const [key, value] of revoked) {
      try { await this.publishConversationAccessRevoked?.(value); }
      catch (error) { console.warn('Could not revoke UniSpace chat access', key, error); }
    }
    return result;
  }

  detail(spaceId, userId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      const roles = await tx.listRoles(spaceId);
      const viewer = members.find((member) => member.userId === userId);
      const channels = (await tx.listChannels(spaceId)).filter((ch) => channelAccess(ch, viewer, space) !== 'NONE')
        .map(({ rules, ...ch }) => ({ ...ch, categoryId: ch.categoryId ?? null, position: ch.position ?? 0,
          canSend: channelAccess({ ...ch, rules }, viewer, space) === 'WRITE' }));
      const allCategories = await tx.listCategories(spaceId);
      const manageChannels = access.isOwner || Boolean(access.role?.permissions.manageChannels);
      const categories = allCategories.map((category) => ({ ...category,
        channelCount: channels.filter((ch) => ch.categoryId === category.id).length,
      })).filter((category) => manageChannels || category.channelCount > 0);
      return {
        ...space,
        access: { ...access, permissions: rolePermissions(access.role) },
        members: members.map((member) => ({ ...member, ...memberCapabilities(space, userId, access.role, member) })),
        roles: roles.map((role) => ({
          ...role,
          isSystem: isSystemRole(role),
          assignable: canAssignRole(space, userId, access.role, role),
          memberCount: members.filter((member) => member.role?.id === role.id).length,
        })),
        channels,
        categories,
        joinRequestsPending: access.isOwner || access.role?.permissions.manageMembers
          ? await tx.pendingJoinRequestCount(spaceId) : 0,
        archivedChannels: access.isOwner || access.role?.permissions.manageChannels
          ? (await tx.listArchivedChannels(spaceId)).map(({ rules, ...ch }) => ch) : [],
      };
    });
  }

  audit(spaceId, userId, paging) {
    return this.inSpace(spaceId, userId, (tx, _space, access) => {
      assert(access.isOwner || access.role?.permissions.manageChannels || access.role?.permissions.manageMembers,
        403, 'SPACE_FORBIDDEN', 'Chỉ người quản trị được xem nhật ký');
      return tx.listAudit(spaceId, paging);
    });
  }

  update(spaceId, userId, input) {
    return this.inSpace(spaceId, userId, async (tx, space, access) => {
      this.requireOwner(access);
      if (space.name !== input.name || space.description !== input.description) {
        await tx.appendAudit(spaceId, userId, 'SPACE_UPDATED', spaceId,
          'Sửa UniSpace: ' + space.name + ' → ' + input.name,
          { before: { name: space.name, description: space.description }, after: input });
      }
      await tx.updateSpace(spaceId, input);
      return { ...space, ...input };
    });
  }

  async setIcon(spaceId, userId, dataUrl) {
    let upload;
    try {
      return await this.inSpace(spaceId, userId, async (tx, space, access) => {
        this.requireOwner(access);
        const before = space.iconUrl ?? null;
        if (dataUrl != null) upload = await this.iconStore.save(spaceId, dataUrl);
        const iconUrl = upload?.iconUrl ?? null;
        if (before !== iconUrl) {
          await tx.setSpaceIcon(spaceId, iconUrl);
          await tx.appendAudit(spaceId, userId, 'SPACE_ICON_UPDATED', spaceId,
            iconUrl ? 'Đổi ảnh đại diện UniSpace' : 'Xóa ảnh đại diện UniSpace',
            { before, after: iconUrl });
        }
        return { spaceId, iconUrl };
      });
    } catch (error) {
      if (upload) await this.iconStore.remove(upload).catch(() => {});
      throw error;
    }
  }

  requireOwner(access) {
    assert(access.isOwner, 403, 'SPACE_OWNER_REQUIRED', 'Chỉ chủ UniSpace có quyền thực hiện');
  }

  async inviteFriends(spaceId, userId) {
    const state = await this.inSpace(spaceId, userId, async (tx, _space, access, members) => {
      requirePermission(access, 'manageMembers');
      return {
        eligible: await tx.inviteFriendIds(userId),
        pending: await tx.pendingMemberRecipientIds(spaceId),
        joined: members.map((member) => member.userId),
      };
    });
    // Profile privacy reads use TV1's pool; release the Space lock/connection before those reads.
    const eligible = new Set(state.eligible);
    const pending = new Set(state.pending);
    const joined = new Set(state.joined);
    const friends = (await this.friendService.list(userId)).filter((friend) => eligible.has(friend.id));
    return friends.map(({ id, username, displayName, avatarUrl, alias }) => ({
      id, username, displayName, avatarUrl, alias,
      status: joined.has(id) ? 'MEMBER' : pending.has(id) ? 'PENDING' : 'AVAILABLE',
    }));
  }

  sendMemberInvitation(spaceId, userId, recipientId, { batch = false } = {}) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      requirePermission(access, 'manageMembers');
      assert(recipientId !== userId, 422, 'CANNOT_INVITE_SELF', 'Không thể mời chính mình');
      if (batch && members.some((member) => member.userId === recipientId)) return { status: 'MEMBER' };
      assert((await tx.inviteFriendIds(userId, recipientId)).includes(recipientId),
        409, 'INVITATION_FRIEND_REQUIRED', 'Chỉ mời bạn bè đang hoạt động và không chặn nhau');
      assert(!members.some((member) => member.userId === recipientId),
        409, 'ALREADY_SPACE_MEMBER', 'Người này đã là thành viên UniSpace');
      // All send/respond/revoke paths lock Space first; duplicate sends reuse the pending invitation.
      const pending = await tx.findPendingMemberInvitation(spaceId, recipientId);
      if (pending) return batch ? { status: 'PENDING', invitationId: pending.id } : pending;
      const invitation = await tx.createMemberInvitation(spaceId, userId, recipientId,
        new Date(Date.now() + 7 * 24 * 3600000).toISOString());
      await tx.appendAudit(spaceId, userId, 'MEMBER_INVITATION_SENT', recipientId,
        'Mời bạn bè vào UniSpace', { invitationId: invitation.id, recipientId, spaceName: space.name });
      return batch ? { status: 'SENT', invitationId: invitation.id } : invitation;
    });
  }

  async sendMemberInvitations(spaceId, userId, recipientIds) {
    // Reject the whole operation before sending anything if the actor cannot manage this Space.
    await this.inSpace(spaceId, userId, (_tx, _space, access) => requirePermission(access, 'manageMembers'));
    const results = [];
    for (const recipientId of recipientIds) {
      try {
        // One transaction per recipient: recheck friendship, roles and existing invitation under the Space lock.
        results.push({ recipientId, ...await this.sendMemberInvitation(spaceId, userId, recipientId, { batch: true }) });
      } catch (error) {
        if (error instanceof ApiError && error.status < 500) {
          results.push({ recipientId, status: 'FAILED', code: error.code, message: error.message });
        } else {
          // Do not turn an unknown failure into success or expose database internals.
          results.push({ recipientId, status: 'FAILED', code: 'INVITATION_SEND_FAILED',
            message: 'Chưa gửi được lời mời. Bạn có thể thử lại người này.' });
        }
      }
    }
    const counts = {};
    for (const status of ['SENT', 'PENDING', 'MEMBER', 'FAILED'])
      counts[status] = results.filter((result) => result.status === status).length;
    return { results, counts };
  }

  listSentMemberInvitations(spaceId, userId, before) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageMembers');
      return tx.listMemberInvitations({ spaceId, before });
    });
  }

  listIncomingMemberInvitations(userId, before) {
    return this.spaces.listMemberInvitations({ recipientId: userId, before, pendingOnly: true });
  }

  revokeMemberInvitation(spaceId, userId, invitationId) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageMembers');
      const invitation = await tx.findMemberInvitation(invitationId, true);
      assert(invitation?.spaceId === spaceId, 404, 'MEMBER_INVITATION_NOT_FOUND', 'Không tìm thấy lời mời');
      assert(['PENDING', 'REVOKED'].includes(invitation.status),
        409, 'MEMBER_INVITATION_RESOLVED', 'Người nhận đã phản hồi lời mời');
      if (invitation.status === 'PENDING') {
        await tx.resolveMemberInvitation(invitationId, 'REVOKED');
        await tx.appendAudit(spaceId, userId, 'MEMBER_INVITATION_REVOKED', invitation.recipientId,
          'Thu hồi lời mời thành viên', { invitationId });
      }
      return { status: 'REVOKED' };
    });
  }

  async respondMemberInvitation(userId, invitationId, action) {
    // Lookup before the transaction, so the consistent-read snapshot starts after the Space lock.
    const found = await this.spaces.findMemberInvitation(invitationId);
    assert(found?.recipientId === userId, 404, 'MEMBER_INVITATION_NOT_FOUND', 'Không tìm thấy lời mời');
    return this.spaces.transaction(async (tx) => {
      const space = await tx.findSpaceForUpdate(found.spaceId);
      assert(space, 404, 'MEMBER_INVITATION_NOT_FOUND', 'UniSpace không còn khả dụng');
      const invitation = await tx.findMemberInvitation(invitationId, true);
      assert(invitation?.recipientId === userId, 404, 'MEMBER_INVITATION_NOT_FOUND', 'Không tìm thấy lời mời');
      const desired = action === 'ACCEPT' ? 'ACCEPTED' : 'DECLINED';
      const members = await tx.listMembers(space.id);
      const existing = members.some((member) => member.userId === userId);
      if (invitation.status !== 'PENDING') {
        assert(invitation.status === desired, 409, 'MEMBER_INVITATION_RESOLVED', 'Lời mời đã được xử lý');
        // Retrying acceptance must never recreate a membership removed afterwards.
        return { status: desired, spaceId: space.id, joined: desired === 'ACCEPTED' && existing };
      }
      assert(Date.parse(invitation.expiresAt) > Date.now(), 410, 'MEMBER_INVITATION_EXPIRED', 'Lời mời đã hết hạn');
      assert(await tx.findJoiningUser(userId), 403, 'INVITE_USER_INACTIVE', 'Tài khoản không còn hoạt động');
      if (action === 'ACCEPT') {
        assert(invitation.inviterId && (await tx.inviteFriendIds(invitation.inviterId, userId)).includes(userId),
          409, 'INVITATION_FRIEND_REQUIRED', 'Lời mời không còn hợp lệ trong quan hệ bạn bè hiện tại');
        if (!existing) {
          const role = (await tx.listRoles(space.id)).find((item) => item.isDefault && item.name === 'Member');
          assert(role, 409, 'SPACE_ROLES_REQUIRED', 'UniSpace chưa có vai trò Member');
          await tx.setMember(space.id, userId, role.id);
          await this.syncMembership(tx, space, { userId, role });
        }
      }
      await tx.resolveMemberInvitation(invitationId, desired);
      await tx.appendAudit(space.id, userId, 'MEMBER_INVITATION_' + desired, userId,
        action === 'ACCEPT' ? 'Chấp nhận lời mời tham gia UniSpace' : 'Từ chối lời mời UniSpace',
        { invitationId, inviterId: invitation.inviterId, alreadyMember: existing });
      return { status: desired, spaceId: space.id, joined: action === 'ACCEPT' };
    });
  }

  createInvite(spaceId, userId, { expiresInHours, maxUses }) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageMembers');
      const token = randomBytes(32).toString('base64url');
      const invite = await tx.createInvite(spaceId, userId, {
        tokenHash: this.inviteHash(token), maxUses,
        expiresAt: new Date(Date.now() + expiresInHours * 3600000).toISOString(),
      });
      await tx.appendAudit(spaceId, userId, 'INVITE_CREATED', invite.id, 'Tạo lời mời vào UniSpace',
        { expiresAt: invite.expiresAt, maxUses });
      return { ...invite, token, link: 'zolo://invite/' + token };
    });
  }

  inviteHash(token) {
    return createHash('sha256').update(token).digest('hex');
  }

  listInvites(spaceId, userId, before) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageMembers');
      const items = await tx.listInvites(spaceId, before);
      return { items, nextBefore: items.length === 50 ? items.at(-1).id : null };
    });
  }

  revokeInvite(spaceId, userId, inviteId) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageMembers');
      const invite = await tx.findInviteById(spaceId, inviteId);
      assert(invite, 404, 'INVITE_NOT_FOUND', 'Không tìm thấy lời mời');
      if (!invite.revokedAt) {
        await tx.revokeInvite(spaceId, inviteId);
        await tx.appendAudit(spaceId, userId, 'INVITE_REVOKED', inviteId, 'Thu hồi lời mời vào UniSpace',
          { inviteId });
      }
      return { revoked: true };
    });
  }

  async withInvite(userId, token, action) {
    const hash = this.inviteHash(token);
    const found = await this.spaces.findInvite(hash);
    assert(found, 404, 'INVITE_NOT_FOUND', 'Không tìm thấy lời mời');
    return this.spaces.transaction(async (tx) => {
      const space = await tx.findSpaceForUpdate(found.spaceId);
      assert(space, 404, 'INVITE_NOT_FOUND', 'Không tìm thấy lời mời hoặc UniSpace');
      const invite = await tx.findInvite(hash, { forUpdate: true });
      assert(invite && !invite.revokedAt, 410, 'INVITE_REVOKED', 'Lời mời đã được thu hồi');
      assert(Date.parse(invite.expiresAt) > Date.now(), 410, 'INVITE_EXPIRED', 'Lời mời đã hết hạn');
      const user = await tx.findJoiningUser(userId);
      assert(user, 403, 'INVITE_USER_INACTIVE', 'Tài khoản không còn hoạt động');
      const members = await tx.listMembers(space.id);
      const existing = members.some((member) => member.userId === userId);
      assert(existing || invite.uses < invite.maxUses, 410, 'INVITE_EXHAUSTED', 'Lời mời đã hết lượt tham gia');
      return action(tx, space, invite, user, members, existing);
    });
  }

  useInvite(userId, token, accept = false) {
    return this.withInvite(userId, token, async (tx, space, invite, user, _members, existing) => {
      const joinPolicy = await tx.getJoinPolicy(space.id);
      assert(!accept || existing || !joinPolicy.enabled, 409, 'JOIN_APPROVAL_REQUIRED',
        'UniSpace yêu cầu duyệt. Hãy trả lời câu hỏi và gửi đơn tham gia');
      if (accept && !existing) {
        const role = (await tx.listRoles(space.id)).find((item) => item.isDefault && item.name === 'Member');
        assert(role, 409, 'SPACE_ROLES_REQUIRED', 'UniSpace chưa có vai trò Member');
        await tx.setMember(space.id, userId, role.id);
        await this.syncMembership(tx, space, { userId, role });
        await tx.consumeInvite(invite.id);
        await tx.appendAudit(space.id, userId, 'MEMBER_JOINED_BY_INVITE', userId,
          user.displayName + ' tham gia qua lời mời', { inviteId: invite.id, username: user.username, role: 'Member' });
      }
      const request = await tx.findLatestJoinRequest(space.id, userId);
      return { spaceId: space.id, name: space.name, description: space.description, joinPolicy,
        joinRequest: request ? publicJoinRequest(request) : null,
        expiresAt: invite.expiresAt, remainingUses: Math.max(0, invite.maxUses - invite.uses - (accept && !existing ? 1 : 0)),
        alreadyMember: existing, joined: accept };
    });
  }

  transferOwner(spaceId, userId, newOwnerId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      this.requireOwner(access);
      assert(newOwnerId !== userId, 422, 'INVALID_NEW_OWNER', 'Chọn thành viên khác để tiếp quản UniSpace');
      const successor = members.find((member) => member.userId === newOwnerId);
      assert(successor, 422, 'INVALID_NEW_OWNER', 'Người tiếp quản phải đang là thành viên UniSpace');
      const activeUser = await tx.findActiveUser(successor.username);
      assert(activeUser?.id === newOwnerId, 422, 'INVALID_NEW_OWNER', 'Tài khoản tiếp quản phải đang hoạt động');
      const roles = await tx.listRoles(spaceId);
      const ownerRole = roles.find((role) => role.name === 'Owner' && role.position === 100);
      const adminRole = roles.find((role) => role.name === 'Admin' && role.position === 50);
      assert(ownerRole && adminRole, 409, 'SPACE_ROLES_REQUIRED', 'UniSpace cần có vai trò hệ thống Owner và Admin');
      await tx.setOwner(spaceId, newOwnerId);
      await tx.setMember(spaceId, userId, adminRole.id);
      await tx.setMember(spaceId, newOwnerId, ownerRole.id);
      const updatedSpace = { ...space, ownerId: newOwnerId };
      await this.syncMembership(tx, updatedSpace, { userId, role: adminRole }, revoked);
      await this.syncMembership(tx, updatedSpace, { userId: newOwnerId, role: ownerRole }, revoked);
      await tx.appendAudit(spaceId, userId, 'OWNER_TRANSFERRED', newOwnerId,
        'Chuyển Owner cho ' + successor.displayName + ' (@' + successor.username + ')',
        { before: { ownerId: userId }, after: { ownerId: newOwnerId },
          previousOwnerRole: 'Admin', username: successor.username });
      return { ownerId: newOwnerId, previousOwnerId: userId, previousOwnerRole: 'Admin' };
    });
  }

  createChannel(spaceId, userId, input) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      requirePermission(access, 'manageChannels');
      const channels = await tx.listChannels(spaceId, { includeArchived: true });
      assert(!channels.some((item) => item.name.toLowerCase() === input.name.toLowerCase()),
        409, 'CHANNEL_NAME_EXISTS', 'Tên kênh đã tồn tại');
      const channel = await this.addChannel(tx, space, userId, input, members);
      await tx.appendAudit(spaceId, userId, 'CHANNEL_CREATED', channel.id, 'Tạo kênh #' + channel.name,
        { before: null, after: channel });
      return channel;
    });
  }

  async addChannel(tx, space, userId, input, members) {
    const categoryId = input.categoryId ?? null;
    if (categoryId != null) assert((await tx.listCategories(space.id)).some((item) => item.id === categoryId),
      404, 'CATEGORY_NOT_FOUND', 'Không tìm thấy danh mục trong UniSpace này');
    const position = nextChannelPosition(await tx.listChannels(space.id, { includeArchived: true }), categoryId);
    let channel = await tx.createChannel(space.id, userId, input);
    await tx.setChannelCategory(space.id, channel.id, categoryId, position);
    channel = { ...channel, categoryId, position };
    if (input.isPrivate !== undefined || input.defaultAccess !== undefined || input.rules !== undefined) {
      const policy = { isPrivate: input.isPrivate ?? false, defaultAccess: input.defaultAccess ?? 'WRITE', rules: input.rules ?? [] };
      const available = members ?? await tx.listMembers(space.id);
      const roles = await tx.listRoles(space.id);
      const keys = policy.rules.map((r) => r.subjectType + ':' + r.subjectId);
      assert(new Set(keys).size === keys.length, 422, 'CHANNEL_RULE_DUPLICATE', 'Quy tắc bị trùng');
      for (const rule of policy.rules) assert(rule.subjectType === 'USER'
        ? available.some((m) => m.userId === rule.subjectId) : roles.some((r) => r.id === rule.subjectId),
        422, 'CHANNEL_RULE_TARGET_INVALID', 'Thành viên/vai trò phải thuộc UniSpace này');
      await tx.setChannelAccess(channel.id, policy);
      channel = { ...channel, ...policy };
    }
    for (const member of members ?? await tx.listMembers(space.id)) {
      await this.syncChannelMember(tx, space, channel, member);
    }
    return channel;
  }

  updateChannel(spaceId, userId, channelId, input) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageChannels');
      const channels = await tx.listChannels(spaceId);
      const channel = channels.find((item) => item.id === channelId);
      assert(channel, 404, 'CHANNEL_NOT_FOUND', 'Không tìm thấy kênh');
      const allChannels = await tx.listChannels(spaceId, { includeArchived: true });
      assert(!allChannels.some((item) => item.id !== channelId
        && item.name.toLowerCase() === input.name.toLowerCase()),
      409, 'CHANNEL_NAME_EXISTS', 'Tên kênh đã tồn tại');
      if (channel.name !== input.name || channel.description !== input.description) {
        await tx.appendAudit(spaceId, userId, 'CHANNEL_UPDATED', channel.id,
          'Sửa kênh #' + channel.name + ' → #' + input.name,
          { before: { name: channel.name, description: channel.description }, after: input });
      }
      await tx.updateChannel(channel, input);
      return { ...channel, ...input };
    });
  }

  archiveChannel(spaceId, userId, channelId) {
    return this.inSpace(spaceId, userId, async (tx, _space, access, _members, revoked) => {
      requirePermission(access, 'manageChannels');
      const channel = (await tx.listChannels(spaceId)).find((item) => item.id === channelId);
      assert(channel, 404, 'CHANNEL_NOT_FOUND', 'Không tìm thấy kênh');
      assert(channel.conversationId != null, 409, 'CHANNEL_NOT_LINKED', 'Kênh chưa có hội thoại để lưu trữ');
      await tx.appendAudit(spaceId, userId, 'CHANNEL_ARCHIVED', channelId, 'Lưu trữ kênh #' + channel.name,
        { conversationId: channel.conversationId, before: { archived: false }, after: { archived: true } });
      await tx.archiveChannel(channel);
      for (const member of await tx.listMembers(spaceId)) {
        this.queueAccessRevocation(revoked, channel.conversationId, member.userId);
      }
      return { archived: true };
    });
  }

  restoreChannel(spaceId, userId, channelId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      requirePermission(access, 'manageChannels');
      const channel = (await tx.listArchivedChannels(spaceId)).find((item) => item.id === channelId);
      if (!channel) {
        const active = (await tx.listChannels(spaceId)).find((item) => item.id === channelId);
        assert(active, 404, 'CHANNEL_NOT_FOUND', 'Không tìm thấy kênh có thể khôi phục');
        return { ...active, canSend: true, archived: false };
      }
      await tx.appendAudit(spaceId, userId, 'CHANNEL_RESTORED', channelId, 'Khôi phục kênh #' + channel.name,
        { conversationId: channel.conversationId, before: { archived: true }, after: { archived: false } });
      await tx.restoreChannel(channel);
      for (const member of members) {
        await this.syncChannelMember(tx, space, channel, member);
      }
      return { ...channel, canSend: true, archived: false };
    });
  }

  async applyRoleOrder(tx, spaceId, actorId, roles, roleIds) {
    const custom = roles.filter((role) => !isSystemRole(role));
    const after = roleIds.map((id, index) => ({
      id, name: custom.find((role) => role.id === id).name, position: 49 - index,
    }));
    if (after.every((item) => custom.find((role) => role.id === item.id).position === item.position)) return;
    const before = custom.map(({ id, name, position }) => ({ id, name, position }));
    for (const role of after) await tx.updateRolePosition(spaceId, role.id, role.position);
    await tx.appendAudit(spaceId, actorId, 'ROLE_ORDER_CHANGED', spaceId, 'Đổi thứ bậc vai trò',
      { before, after });
  }

  reorderRoles(spaceId, userId, roleIds) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      this.requireOwner(access);
      const roles = await tx.listRoles(spaceId);
      const custom = roles.filter((role) => !isSystemRole(role));
      assert(roleIds.length === custom.length && new Set(roleIds).size === roleIds.length
        && roleIds.every((id) => custom.some((role) => role.id === id)),
      409, 'ROLE_ORDER_STALE', 'Danh sách vai trò đã thay đổi. Tải lại trước khi sắp xếp');
      await this.applyRoleOrder(tx, spaceId, userId, roles, roleIds);
      return { roleIds, roles: await tx.listRoles(spaceId) };
    });
  }

  createRole(spaceId, userId, input) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      this.requireOwner(access);
      const roles = await tx.listRoles(spaceId);
      const custom = roles.filter((role) => !isSystemRole(role));
      assert(custom.length < 49, 409, 'ROLE_LIMIT', 'UniSpace tối đa 49 vai trò tùy chỉnh');
      assert(!roles.some((item) => item.name.toLowerCase() === input.name.toLowerCase()),
        409, 'ROLE_NAME_EXISTS', 'Tên vai trò đã tồn tại');
      const role = await tx.createRole(spaceId, { ...input, position: 49 - custom.length, isDefault: false });
      await this.applyRoleOrder(tx, spaceId, userId, [...roles, role], [...custom.map((item) => item.id), role.id]);
      await tx.appendAudit(spaceId, userId, 'ROLE_CREATED', role.id, 'Tạo vai trò ' + role.name,
        { before: null, after: role });
      return role;
    });
  }

  updateRole(spaceId, userId, roleId, input) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      this.requireOwner(access);
      const roles = await tx.listRoles(spaceId);
      const role = roles.find((item) => item.id === roleId);
      assert(role, 404, 'ROLE_NOT_FOUND', 'Không tìm thấy vai trò trong UniSpace này');
      if (isSystemRole(role)) assert(Object.keys(input).every((key) => key === 'colorHex'),
        403, 'SYSTEM_ROLE_PROTECTED', 'Vai trò hệ thống chỉ được đổi màu');
      const updated = { ...role, ...input, permissions: { ...role.permissions, ...input.permissions } };
      assert(!roles.some((item) => item.id !== roleId
        && item.name.toLowerCase() === updated.name.toLowerCase()),
      409, 'ROLE_NAME_EXISTS', 'Tên vai trò đã tồn tại');
      if (role.name !== updated.name || (role.colorHex ?? null) !== (updated.colorHex ?? null)
          || JSON.stringify(role.permissions) !== JSON.stringify(updated.permissions)) {
        await tx.appendAudit(spaceId, userId, 'ROLE_UPDATED', roleId, 'Sửa vai trò ' + role.name + ' → ' + updated.name,
          { before: role, after: updated });
      }
      await tx.updateRole(spaceId, roleId, updated);
      for (const member of members.filter((item) => item.role?.id === roleId)) {
        await this.syncMembership(tx, space, { ...member, role: updated }, revoked);
      }
      return updated;
    });
  }

  deleteRole(spaceId, userId, roleId, replacementRoleId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      this.requireOwner(access);
      const roles = await tx.listRoles(spaceId);
      requireCustomRole(roles, roleId);
      const affected = members.filter((member) => member.role?.id === roleId);
      assert(affected.length === 0 || replacementRoleId != null,
        409, 'ROLE_IN_USE', 'Chọn vai trò thay thế cho các thành viên đang sử dụng');
      const replacement = replacementRoleId == null
        ? roles.find((role) => role.isDefault)
        : roles.find((role) => role.id === replacementRoleId);
      assert(replacement && replacement.id !== roleId && replacement.position < 100,
        422, 'INVALID_REPLACEMENT_ROLE', 'Vai trò thay thế phải thuộc UniSpace này và khác Owner');
      await tx.appendAudit(spaceId, userId, 'ROLE_DELETED', roleId,
        'Xóa vai trò ' + roles.find((role) => role.id === roleId).name + ', chuyển sang ' + replacement.name,
        { before: roles.find((role) => role.id === roleId), after: replacement,
          affectedMemberIds: affected.map((member) => member.userId) });
      await tx.replaceRoleMembers(spaceId, roleId, replacement.id);
      for (const member of affected) {
        await this.syncMembership(tx, space, { ...member, role: replacement }, revoked);
      }
      await tx.deleteRole(spaceId, roleId);
      return { deleted: true, replacementRoleId: replacement.id, affectedMembers: affected.length };
    });
  }

  addMember(spaceId, userId, username) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      requirePermission(access, 'manageMembers');
      const user = await tx.findActiveUser(username);
      assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản đang hoạt động với username này');
      const existing = members.find((member) => member.userId === user.id);
      if (existing) return existing;
      const role = (await tx.listRoles(spaceId)).find((item) => item.isDefault);
      const member = { userId: user.id, username: user.username, displayName: user.displayName, role: role ?? null };
      await tx.appendAudit(spaceId, userId, 'MEMBER_ADDED', user.id, 'Thêm thành viên ' + user.displayName,
        { username: user.username, before: null, after: member.role });
      await tx.setMember(spaceId, user.id, member.role?.id ?? null);
      await this.syncMembership(tx, space, member, revoked);
      return member;
    });
  }

  changeRole(spaceId, userId, memberId, roleId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      assert(memberId !== space.ownerId, 403, 'SPACE_OWNER_PROTECTED', 'Không thể đổi vai trò của chủ UniSpace');
      const member = members.find((item) => item.userId === memberId);
      assert(member, 404, 'MEMBER_NOT_FOUND', 'Không tìm thấy thành viên');
      assert(canManageMember(space, userId, access.role, member, 'manageRoles'),
        403, 'ROLE_HIERARCHY_REQUIRED', 'Cần quyền đổi vai trò và thứ bậc cao hơn thành viên');
      const role = (await tx.listRoles(spaceId)).find((item) => item.id === roleId && item.position < 100);
      assert(role, 422, 'INVALID_ROLE', 'Vai trò không hợp lệ trong UniSpace này');
      assert(canAssignRole(space, userId, access.role, role),
        403, 'ROLE_HIERARCHY_REQUIRED', 'Chỉ gán vai trò thấp hơn vai trò của bạn');
      if (member.role?.id === role.id) return member;
      await tx.appendAudit(spaceId, userId, 'MEMBER_ROLE_CHANGED', memberId,
        'Đổi vai trò của ' + member.displayName + ': ' + (member.role?.name ?? 'Member') + ' → ' + role.name,
        { username: member.username, before: member.role, after: role });
      await tx.setMember(spaceId, memberId, role.id);
      const updated = { ...member, role };
      await this.syncMembership(tx, space, updated, revoked);
      return updated;
    });
  }

  queueAccessRevocation(revoked, conversationId, userId) {
    if (!revoked || conversationId == null || userId == null) return;
    revoked.set(conversationId + ':' + userId, { conversationId, userId });
  }

  async syncChannelMember(tx, space, channel, member, revoked = null) {
    if (channelAccess(channel, member, space) === 'NONE') {
      const removed = await tx.removeConversationMember(channel.conversationId, member.userId);
      if (removed?.affectedRows > 0 || removed === true) {
        this.queueAccessRevocation(revoked, channel.conversationId, member.userId);
      }
    } else {
      await tx.setConversationMember(channel.conversationId, member.userId, conversationRole(space, member));
    }
  }

  channelPermissions(spaceId, userId, channelId, input = null) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      requirePermission(access, 'manageChannels');
      const channel = (await tx.listChannels(spaceId)).find((ch) => ch.id === channelId);
      assert(channel, 404, 'CHANNEL_NOT_FOUND', 'Không tìm thấy kênh đang hoạt động');
      if (!input) return { isPrivate: Boolean(channel.isPrivate), defaultAccess: channel.defaultAccess ?? 'WRITE', rules: channel.rules ?? [] };
      const roles = await tx.listRoles(spaceId);
      const keys = input.rules.map((rule) => rule.subjectType + ':' + rule.subjectId);
      assert(new Set(keys).size === keys.length, 422, 'CHANNEL_RULE_DUPLICATE', 'Mỗi thành viên/vai trò chỉ có một quy tắc');
      for (const rule of input.rules) {
        assert(rule.subjectType === 'USER' ? members.some((m) => m.userId === rule.subjectId)
          : roles.some((r) => r.id === rule.subjectId), 422, 'CHANNEL_RULE_TARGET_INVALID', 'Thành viên/vai trò phải thuộc UniSpace này');
      }
      const before = structuredClone({ isPrivate: Boolean(channel.isPrivate), defaultAccess: channel.defaultAccess ?? 'WRITE', rules: channel.rules ?? [] });
      await tx.setChannelAccess(channelId, input);
      const updated = { ...channel, ...input };
      for (const member of members) await this.syncChannelMember(tx, space, updated, member, revoked);
      await tx.appendAudit(spaceId, userId, 'CHANNEL_ACCESS_UPDATED', channelId, 'Đổi quyền kênh #' + channel.name,
        { before, after: input });
      return input;
    });
  }

  async syncMembership(tx, space, member, revoked = null) {
    await tx.completePendingJoinRequests(space.id, member.userId);
    for (const channel of await tx.listChannels(space.id)) {
      if (channel.conversationId != null) {
        await this.syncChannelMember(tx, space, channel, member, revoked);
      }
    }
  }

  removeMember(spaceId, userId, memberId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      assert(memberId !== space.ownerId, 403, 'SPACE_OWNER_PROTECTED', 'Chủ UniSpace không thể rời hoặc bị xóa');
      if (userId !== memberId) requirePermission(access, 'manageMembers');
      const member = members.find((item) => item.userId === memberId);
      if (!member) return { removed: true };
      assert(userId === memberId || canManageMember(space, userId, access.role, member, 'manageMembers'),
        403, 'ROLE_HIERARCHY_REQUIRED', 'Chỉ quản lý được thành viên có vai trò thấp hơn bạn');
      await tx.appendAudit(spaceId, userId, userId === memberId ? 'MEMBER_LEFT' : 'MEMBER_REMOVED', memberId,
        userId === memberId ? member.displayName + ' rời UniSpace' : 'Xóa thành viên ' + member.displayName,
        { username: member.username, before: member.role, after: null });
      await tx.clearChannelUserRules(spaceId, memberId);
      await tx.removeMember(spaceId, memberId);
      for (const channel of await tx.listChannels(spaceId, { includeArchived: true })) {
        this.queueAccessRevocation(revoked, channel.conversationId, memberId);
      }
      await tx.removeChannelMemberships(spaceId, memberId);
      return { removed: true };
    });
  }

  archive(spaceId, userId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members, revoked) => {
      this.requireOwner(access);
      await tx.appendAudit(spaceId, userId, 'SPACE_ARCHIVED', spaceId, 'Lưu trữ UniSpace',
        { before: { archived: false }, after: { archived: true } });
      const channels = await tx.listChannels(spaceId, { includeArchived: true });
      await tx.archiveSpace(spaceId);
      for (const channel of channels) {
        for (const member of members) {
          this.queueAccessRevocation(revoked, channel.conversationId, member.userId);
        }
      }
      return { archived: true };
    });
  }
}
