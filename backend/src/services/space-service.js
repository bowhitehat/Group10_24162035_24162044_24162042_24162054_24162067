import { assert } from '../utils/api-error.js';

const defaultRoles = [
  { name: 'Owner', position: 100, permissions: { manageChannels: true, manageMembers: true } },
  { name: 'Admin', position: 50, permissions: { manageChannels: true, manageMembers: true } },
  { name: 'Member', position: 0, permissions: { manageChannels: false, manageMembers: false } },
];

function conversationRole(space, member) {
  if (member.userId === space.ownerId) return 'OWNER';
  return member.role?.permissions.manageChannels ? 'ADMIN' : 'MEMBER';
}

function requirePermission(access, permission) {
  assert(access.isOwner || access.role?.permissions[permission], 403, 'SPACE_FORBIDDEN',
    'Bạn không có quyền thực hiện thao tác này');
}

export class SpaceService {
  constructor(spaces) {
    this.spaces = spaces;
  }

  list(userId) {
    return this.spaces.list(userId);
  }

  create(userId, input) {
    return this.spaces.transaction(async (tx) => {
      const space = await tx.createSpace(userId, input);
      const roles = [];
      for (const role of defaultRoles) {
        roles.push(await tx.createRole(space.id, { ...role, isDefault: role.name === 'Member' }));
      }
      await tx.setMember(space.id, userId, roles[0].id);
      await this.addChannel(tx, space, userId, { name: 'chung', description: 'Kênh trò chuyện chung' });
      return space;
    });
  }

  async inSpace(spaceId, userId, action) {
    return this.spaces.transaction(async (tx) => {
      const space = await tx.findSpaceForUpdate(spaceId);
      assert(space, 404, 'SPACE_NOT_FOUND', 'Không tìm thấy UniSpace');
      const members = await tx.listMembers(spaceId);
      const member = members.find((item) => item.userId === userId);
      assert(member, 404, 'SPACE_NOT_FOUND', 'Không tìm thấy UniSpace');
      const access = { isOwner: space.ownerId === userId, role: member.role };
      return action(tx, space, access, members);
    });
  }

  detail(spaceId, userId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => ({
      ...space,
      access,
      members,
      roles: await tx.listRoles(spaceId),
      channels: await tx.listChannels(spaceId),
    }));
  }

  update(spaceId, userId, input) {
    return this.inSpace(spaceId, userId, async (tx, space, access) => {
      this.requireOwner(access);
      await tx.updateSpace(spaceId, input);
      return { ...space, ...input };
    });
  }

  requireOwner(access) {
    assert(access.isOwner, 403, 'SPACE_OWNER_REQUIRED', 'Chỉ chủ UniSpace có quyền thực hiện');
  }

  createChannel(spaceId, userId, input) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      requirePermission(access, 'manageChannels');
      const channels = await tx.listChannels(spaceId, { includeArchived: true });
      assert(!channels.some((item) => item.name.toLowerCase() === input.name.toLowerCase()),
        409, 'CHANNEL_NAME_EXISTS', 'Tên kênh đã tồn tại');
      return this.addChannel(tx, space, userId, input, members);
    });
  }

  async addChannel(tx, space, userId, input, members) {
    const channel = await tx.createChannel(space.id, userId, input);
    for (const member of members ?? await tx.listMembers(space.id)) {
      await tx.setConversationMember(channel.conversationId, member.userId, conversationRole(space, member));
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
      await tx.updateChannel(channel, input);
      return { ...channel, ...input };
    });
  }

  archiveChannel(spaceId, userId, channelId) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      requirePermission(access, 'manageChannels');
      const channel = (await tx.listChannels(spaceId)).find((item) => item.id === channelId);
      assert(channel, 404, 'CHANNEL_NOT_FOUND', 'Không tìm thấy kênh');
      assert(channel.conversationId != null, 409, 'CHANNEL_NOT_LINKED', 'Kênh chưa có hội thoại để lưu trữ');
      await tx.archiveChannel(channel);
      return { archived: true };
    });
  }

  createRole(spaceId, userId, input) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      this.requireOwner(access);
      const roles = await tx.listRoles(spaceId);
      assert(!roles.some((item) => item.name.toLowerCase() === input.name.toLowerCase()),
        409, 'ROLE_NAME_EXISTS', 'Tên vai trò đã tồn tại');
      return tx.createRole(spaceId, { ...input, position: 10, isDefault: false });
    });
  }

  addMember(spaceId, userId, username) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      requirePermission(access, 'manageMembers');
      const user = await tx.findActiveUser(username);
      assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản đang hoạt động với username này');
      const existing = members.find((member) => member.userId === user.id);
      if (existing) return existing;
      const role = (await tx.listRoles(spaceId)).find((item) => item.isDefault);
      const member = { userId: user.id, username: user.username, displayName: user.displayName, role: role ?? null };
      await tx.setMember(spaceId, user.id, member.role?.id ?? null);
      await this.syncMembership(tx, space, member);
      return member;
    });
  }

  changeRole(spaceId, userId, memberId, roleId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      this.requireOwner(access);
      assert(memberId !== space.ownerId, 403, 'SPACE_OWNER_PROTECTED', 'Không thể đổi vai trò của chủ UniSpace');
      const member = members.find((item) => item.userId === memberId);
      assert(member, 404, 'MEMBER_NOT_FOUND', 'Không tìm thấy thành viên');
      const role = (await tx.listRoles(spaceId)).find((item) => item.id === roleId && item.position < 100);
      assert(role, 422, 'INVALID_ROLE', 'Vai trò không hợp lệ trong UniSpace này');
      await tx.setMember(spaceId, memberId, role.id);
      const updated = { ...member, role };
      await this.syncMembership(tx, space, updated);
      return updated;
    });
  }

  async syncMembership(tx, space, member) {
    const role = conversationRole(space, member);
    for (const channel of await tx.listChannels(space.id)) {
      if (channel.conversationId != null) {
        await tx.setConversationMember(channel.conversationId, member.userId, role);
      }
    }
  }

  removeMember(spaceId, userId, memberId) {
    return this.inSpace(spaceId, userId, async (tx, space, access, members) => {
      assert(memberId !== space.ownerId, 403, 'SPACE_OWNER_PROTECTED', 'Chủ UniSpace không thể rời hoặc bị xóa');
      if (userId !== memberId) requirePermission(access, 'manageMembers');
      const member = members.find((item) => item.userId === memberId);
      if (!member) return { removed: true };
      assert(access.isOwner || userId === memberId || !member.role || member.role.isDefault,
        403, 'SPACE_OWNER_REQUIRED', 'Chỉ chủ UniSpace có thể xóa thành viên có vai trò quản lý hoặc tùy chỉnh');
      await tx.removeMember(spaceId, memberId);
      await tx.removeChannelMemberships(spaceId, memberId);
      return { removed: true };
    });
  }

  archive(spaceId, userId) {
    return this.inSpace(spaceId, userId, async (tx, _space, access) => {
      this.requireOwner(access);
      await tx.archiveSpace(spaceId);
      return { archived: true };
    });
  }
}
