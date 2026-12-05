import { assert } from '../utils/api-error.js';

// Explicit member overrides role. Owner/channel managers retain recovery access.
export function channelAccess(channel, member, space) {
  if (!member) return 'NONE';
  if (member.userId === space.ownerId || member.role?.permissions?.manageChannels) return 'WRITE';
  const rules = channel.rules ?? [];
  const rule = rules.find((r) => r.subjectType === 'USER' && r.subjectId === member.userId)
    ?? rules.find((r) => r.subjectType === 'ROLE' && r.subjectId === member.role?.id);
  return rule?.access ?? (channel.isPrivate ? 'NONE' : channel.defaultAccess ?? 'WRITE');
}

export async function conversationAccess(db, conversationId, userId, write = false) {
  const [[row]] = await db.query(`SELECT cm.user_id, cm.role AS memberRole,
    c.type AS convType, c.is_locked AS isLocked, c.archived_at AS archivedAt,
    ch.id AS channelId, ch.is_private AS isPrivate,
    s.owner_id AS ownerId, s.deleted_at AS spaceDeleted, sm.user_id AS spaceMember,
    r.permissions, COALESCE(p.default_access, 'WRITE') AS defaultAccess,
    ur.access AS userAccess, rr.access AS roleAccess
    FROM conversations c JOIN conversation_members cm ON cm.conversation_id = c.id
      AND cm.user_id = ? AND cm.left_at IS NULL
    LEFT JOIN channels ch ON ch.conversation_id = c.id
    LEFT JOIN spaces s ON s.id = ch.space_id
    LEFT JOIN space_members sm ON sm.space_id = s.id AND sm.user_id = ? AND sm.left_at IS NULL
    LEFT JOIN space_roles r ON r.id = sm.role_id AND r.space_id = s.id
    LEFT JOIN channel_access_policies p ON p.channel_id = ch.id
    LEFT JOIN channel_access_rules ur ON ur.channel_id = ch.id AND ur.user_id = ?
    LEFT JOIN channel_access_rules rr ON rr.channel_id = ch.id AND rr.role_id = sm.role_id
    WHERE c.id = ? AND c.deleted_at IS NULL`, [userId, userId, userId, conversationId]);
  assert(row, 403, 'NOT_A_MEMBER', 'Bạn không có quyền xem hội thoại này');
  let access = 'WRITE';
  if (row.channelId != null) {
    assert(row.spaceMember && row.spaceDeleted == null, 403, 'CHANNEL_FORBIDDEN', 'Bạn không có quyền xem kênh này');
    const permissions = typeof row.permissions === 'string' ? JSON.parse(row.permissions) : row.permissions;
    access = row.ownerId === userId || permissions?.manageChannels ? 'WRITE'
      : row.userAccess ?? row.roleAccess ?? (row.isPrivate ? 'NONE' : row.defaultAccess);
    assert(access !== 'NONE', 403, 'CHANNEL_FORBIDDEN', 'Bạn không có quyền xem kênh này');
    assert(!write || access === 'WRITE', 403, 'CHANNEL_READ_ONLY', 'Kênh chỉ đọc: bạn không có quyền gửi');
  } else if (row.convType === 'GROUP') {
    if (row.archivedAt != null) {
      access = 'READ';
      assert(!write, 403, 'GROUP_ARCHIVED', 'Nhóm đã lưu trữ: hãy khôi phục để tiếp tục nhắn tin');
    } else if (row.isLocked) {
      const canManage = row.memberRole === 'OWNER' || row.memberRole === 'ADMIN';
      access = canManage ? 'WRITE' : 'READ';
      assert(!write || canManage, 403, 'GROUP_LOCKED', 'Nhóm đã bị khóa: chỉ Nhóm trưởng và Nhóm phó có thể nhắn tin');
    }
  }
  return { canSend: access === 'WRITE', memberRole: row.memberRole, isLocked: Boolean(row.isLocked), archivedAt: row.archivedAt ?? null };
}

// Archived Collaboration channels keep their Poll/Task data, but never bypass channel visibility.
export async function archivedChannelAccess(db, channelId, userId) {
  const [[row]] = await db.query(`SELECT ch.is_private AS isPrivate, s.owner_id AS ownerId, r.permissions,
    COALESCE(p.default_access, 'WRITE') AS defaultAccess, ur.access AS userAccess, rr.access AS roleAccess
    FROM channels ch JOIN spaces s ON s.id = ch.space_id AND s.deleted_at IS NULL
    JOIN space_members sm ON sm.space_id = s.id AND sm.user_id = ? AND sm.left_at IS NULL
    LEFT JOIN space_roles r ON r.id = sm.role_id AND r.space_id = s.id
    LEFT JOIN channel_access_policies p ON p.channel_id = ch.id
    LEFT JOIN channel_access_rules ur ON ur.channel_id = ch.id AND ur.user_id = ?
    LEFT JOIN channel_access_rules rr ON rr.channel_id = ch.id AND rr.role_id = sm.role_id
    WHERE ch.id = ?`, [userId, userId, channelId]);
  assert(row, 403, 'CHANNEL_FORBIDDEN', 'Bạn không có quyền xem kênh này');
  const permissions = typeof row.permissions === 'string' ? JSON.parse(row.permissions) : row.permissions;
  const access = row.ownerId === userId || permissions?.manageChannels ? 'WRITE'
    : row.userAccess ?? row.roleAccess ?? (row.isPrivate ? 'NONE' : row.defaultAccess);
  assert(access !== 'NONE', 403, 'CHANNEL_FORBIDDEN', 'Bạn không có quyền xem kênh này');
  return { canSend: access === 'WRITE' };
}
