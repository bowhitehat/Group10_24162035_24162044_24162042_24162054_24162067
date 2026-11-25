import { ApiError } from '../utils/api-error.js';

const uniSpaceScope = '(? OR NOT EXISTS (SELECT 1 FROM collaboration_groups g WHERE g.space_id = s.id))';

const spaceFields = 's.id, s.owner_id AS ownerId, s.name, s.description, s.visibility';
const roleFields = 'id, name, position, permissions, is_default AS isDefault';
const channelFields = 'ch.id, ch.space_id AS spaceId, ch.conversation_id AS conversationId, ch.name, ch.description, ch.type';

function mapRole(row) {
  if (row.id == null) return null;
  const permissions = typeof row.permissions === 'string' ? JSON.parse(row.permissions) : row.permissions;
  return { ...row, permissions: permissions ?? {}, isDefault: Boolean(row.isDefault) };
}

export class MySqlSpaceRepository {
  constructor(db, { includeCollaborationGroups = false } = {}) {
    this.db = db;
    this.includeCollaborationGroups = includeCollaborationGroups;
  }

  async transaction(action) {
    const connection = await this.db.getConnection();
    try {
      await connection.beginTransaction();
      const tx = new MySqlSpaceRepository(connection, {
        includeCollaborationGroups: this.includeCollaborationGroups,
      });
      const result = await action(tx);
      await connection.commit();
      return result;
    } catch (error) {
      await connection.rollback();
      if (error.code === 'ER_DUP_ENTRY') {
        throw new ApiError(409, 'SPACE_NAME_CONFLICT', 'Tên kênh hoặc vai trò đã tồn tại');
      }
      throw error;
    } finally {
      connection.release();
    }
  }

  async rows(sql, values) {
    const [result] = await this.db.execute(sql, values);
    return result;
  }

  appendAudit(spaceId, actorId, action, targetId, summary, details) {
    return this.rows(`INSERT INTO space_audit_logs
      (space_id, actor_id, actor_name, actor_username, action, target_id, summary, details, created_at)
      SELECT ?, id, display_name, username, ?, ?, ?, ?, UTC_TIMESTAMP(3) FROM users WHERE id = ?`,
    [spaceId, action, targetId, summary, JSON.stringify(details), actorId]);
  }

  async listAudit(spaceId, { before, limit }) {
    const rows = await this.rows(`SELECT id, actor_id AS actorId, actor_name AS actorName,
      actor_username AS actorUsername, action, target_id AS targetId, summary, details,
      created_at AS createdAt FROM space_audit_logs
      WHERE space_id = ? AND (? IS NULL OR id < ?) ORDER BY id DESC LIMIT ${limit + 1}`,
    [spaceId, before ?? null, before ?? null]);
    const items = rows.slice(0, limit).map((row) => ({
      ...row, details: typeof row.details === 'string' ? JSON.parse(row.details) : row.details,
      createdAt: row.createdAt instanceof Date ? row.createdAt.toISOString()
        : new Date(row.createdAt.replace(' ', 'T') + 'Z').toISOString(),
    }));
    return { items, nextBefore: rows.length > limit ? items.at(-1).id : null };
  }

  async createInvite(spaceId, userId, { tokenHash, expiresAt, maxUses }) {
    const result = await this.rows(`INSERT INTO space_invites
      (space_id, created_by, token_hash, expires_at, max_uses, created_at)
      VALUES (?, ?, ?, ?, ?, UTC_TIMESTAMP(3))`,
    [spaceId, userId, tokenHash, expiresAt.slice(0, 23).replace('T', ' '), maxUses]);
    return { id: result.insertId, spaceId, createdBy: userId, expiresAt, maxUses, uses: 0, revokedAt: null };
  }

  async findInvite(tokenHash, { forUpdate = false } = {}) {
    const rows = await this.rows('SELECT id, space_id AS spaceId, created_by AS createdBy, '
      + 'expires_at AS expiresAt, max_uses AS maxUses, uses, revoked_at AS revokedAt '
      + 'FROM space_invites WHERE token_hash = ?' + (forUpdate ? ' FOR UPDATE' : ''), [tokenHash]);
    return rows[0] ? this.mapInvite(rows[0]) : null;
  }

  mapInvite(row) {
    const utc = (value) => value == null ? null : value instanceof Date ? value.toISOString()
      : new Date(value.replace(' ', 'T') + 'Z').toISOString();
    return { ...row, expiresAt: utc(row.expiresAt), revokedAt: utc(row.revokedAt) };
  }

  async findInviteById(spaceId, inviteId) {
    const rows = await this.rows('SELECT id, revoked_at AS revokedAt FROM space_invites WHERE space_id = ? AND id = ?',
      [spaceId, inviteId]);
    return rows[0];
  }

  async listInvites(spaceId, before) {
    const rows = await this.rows(`SELECT id, space_id AS spaceId, created_by AS createdBy,
      expires_at AS expiresAt, max_uses AS maxUses, uses, revoked_at AS revokedAt
      FROM space_invites WHERE space_id = ? AND (? IS NULL OR id < ?) ORDER BY id DESC LIMIT 50`,
    [spaceId, before ?? null, before ?? null]);
    return rows.map((row) => this.mapInvite(row));
  }

  revokeInvite(spaceId, inviteId) {
    return this.rows('UPDATE space_invites SET revoked_at = UTC_TIMESTAMP(3) WHERE space_id = ? AND id = ?',
      [spaceId, inviteId]);
  }

  consumeInvite(inviteId) {
    return this.rows('UPDATE space_invites SET uses = uses + 1 WHERE id = ?', [inviteId]);
  }

  async findJoiningUser(userId) {
    const rows = await this.rows(`SELECT id, username, display_name AS displayName
      FROM users WHERE id = ? AND account_status = 'ACTIVE'`, [userId]);
    return rows[0];
  }

  list(userId) {
    return this.rows(`SELECT ${spaceFields} FROM spaces s
      JOIN space_members m ON m.space_id = s.id
      WHERE m.user_id = ? AND m.left_at IS NULL AND s.deleted_at IS NULL AND ${uniSpaceScope}
      ORDER BY s.id DESC`, [userId, this.includeCollaborationGroups]);
  }

  async findSpaceForUpdate(spaceId) {
    const rows = await this.rows(`SELECT ${spaceFields} FROM spaces s
      WHERE s.id = ? AND s.deleted_at IS NULL AND ${uniSpaceScope} FOR UPDATE`, [spaceId, this.includeCollaborationGroups]);
    return rows[0];
  }

  async findActiveUser(username) {
    const rows = await this.rows(`SELECT id, username, display_name AS displayName
      FROM users WHERE username = ? AND account_status = 'ACTIVE'`, [username]);
    return rows[0];
  }

  async createSpace(ownerId, { name, description }) {
    const result = await this.rows('INSERT INTO spaces (owner_id, name, description) VALUES (?, ?, ?)',
      [ownerId, name, description]);
    return { id: result.insertId, ownerId, name, description, visibility: 'INVITE_ONLY' };
  }

  setOwner(spaceId, ownerId) {
    return this.rows('UPDATE spaces SET owner_id = ? WHERE id = ?', [ownerId, spaceId]);
  }

  updateSpace(spaceId, { name, description }) {
    return this.rows('UPDATE spaces SET name = ?, description = ? WHERE id = ?', [name, description, spaceId]);
  }

  async listRoles(spaceId) {
    const rows = await this.rows(`SELECT ${roleFields} FROM space_roles
      WHERE space_id = ? ORDER BY position DESC, id`, [spaceId]);
    return rows.map(mapRole);
  }

  async createRole(spaceId, { name, position, permissions, isDefault }) {
    const result = await this.rows(`INSERT INTO space_roles (space_id, name, position, permissions, is_default)
      VALUES (?, ?, ?, ?, ?)`, [spaceId, name, position, JSON.stringify(permissions), isDefault]);
    return { id: result.insertId, name, position, permissions, isDefault };
  }

  updateRole(spaceId, roleId, { name, permissions }) {
    return this.rows('UPDATE space_roles SET name = ?, permissions = ? WHERE space_id = ? AND id = ?',
      [name, JSON.stringify(permissions), spaceId, roleId]);
  }

  replaceRoleMembers(spaceId, roleId, replacementRoleId) {
    return this.rows('UPDATE space_members SET role_id = ? WHERE space_id = ? AND role_id = ?',
      [replacementRoleId, spaceId, roleId]);
  }

  deleteRole(spaceId, roleId) {
    return this.rows('DELETE FROM space_roles WHERE space_id = ? AND id = ?', [spaceId, roleId]);
  }

  async listMembers(spaceId) {
    const rows = await this.rows(`SELECT u.id AS userId, u.username, u.display_name AS displayName,
      r.id, r.name, r.position, r.permissions, r.is_default AS isDefault
      FROM space_members m JOIN users u ON u.id = m.user_id
      LEFT JOIN space_roles r ON r.id = m.role_id AND r.space_id = m.space_id
      WHERE m.space_id = ? AND m.left_at IS NULL
      ORDER BY r.position DESC, u.id`, [spaceId]);
    return rows.map(({ userId, username, displayName, ...role }) => ({
      userId, username, displayName, role: mapRole(role),
    }));
  }

  setMember(spaceId, userId, roleId) {
    return this.rows(`INSERT INTO space_members (space_id, user_id, role_id) VALUES (?, ?, ?)
      ON DUPLICATE KEY UPDATE role_id = ?, joined_at = IF(left_at IS NULL, joined_at, NOW(3)), left_at = NULL`,
    [spaceId, userId, roleId, roleId]);
  }

  removeMember(spaceId, userId) {
    return this.rows('UPDATE space_members SET left_at = NOW(3) WHERE space_id = ? AND user_id = ?',
      [spaceId, userId]);
  }

  listChannels(spaceId, { includeArchived = false } = {}) {
    return this.rows(`SELECT ${channelFields} FROM channels ch
      LEFT JOIN conversations c ON c.id = ch.conversation_id
      WHERE ch.space_id = ? AND (ch.is_private = FALSE AND c.deleted_at IS NULL OR ?)
      ORDER BY ch.position, ch.id`, [spaceId, includeArchived]);
  }

  listArchivedChannels(spaceId) {
    return this.rows(`SELECT ${channelFields} FROM channels ch
      JOIN conversations c ON c.id = ch.conversation_id
      WHERE ch.space_id = ? AND ch.is_private = FALSE AND c.deleted_at IS NOT NULL
        AND c.type = 'GROUP' AND ch.type IN ('TEXT', 'ANNOUNCEMENT')
      ORDER BY ch.position, ch.id`, [spaceId]);
  }

  async createChannel(spaceId, userId, { name, description }) {
    const conversation = await this.rows(
      "INSERT INTO conversations (type, title, created_by) VALUES ('GROUP', ?, ?)", [name, userId],
    );
    const conversationId = conversation.insertId;
    const channel = await this.rows(`INSERT INTO channels (space_id, conversation_id, name, description, created_by)
      VALUES (?, ?, ?, ?, ?)`, [spaceId, conversationId, name, description, userId]);
    return { id: channel.insertId, spaceId, conversationId, name, description, type: 'TEXT' };
  }

  async updateChannel(channel, { name, description }) {
    await this.rows('UPDATE channels SET name = ?, description = ? WHERE id = ?', [name, description, channel.id]);
    if (channel.conversationId != null) {
      await this.rows('UPDATE conversations SET title = ? WHERE id = ?', [name, channel.conversationId]);
    }
  }

  async archiveChannel({ conversationId }) {
    await this.rows('UPDATE conversations SET deleted_at = NOW(3) WHERE id = ?', [conversationId]);
    await this.rows(`UPDATE conversation_members SET left_at = NOW(3)
      WHERE conversation_id = ? AND left_at IS NULL`, [conversationId]);
  }

  restoreChannel({ conversationId }) {
    return this.rows('UPDATE conversations SET deleted_at = NULL WHERE id = ?', [conversationId]);
  }

  setConversationMember(conversationId, userId, role) {
    return this.rows(`INSERT INTO conversation_members (conversation_id, user_id, role) VALUES (?, ?, ?)
      ON DUPLICATE KEY UPDATE role = ?, joined_at = IF(left_at IS NULL, joined_at, NOW(3)), left_at = NULL`,
    [conversationId, userId, role, role]);
  }

  removeChannelMemberships(spaceId, userId) {
    return this.rows(`UPDATE conversation_members m JOIN channels ch ON ch.conversation_id = m.conversation_id
      SET m.left_at = NOW(3) WHERE ch.space_id = ? AND m.user_id = ? AND m.left_at IS NULL`, [spaceId, userId]);
  }

  async archiveSpace(spaceId) {
    await this.rows('UPDATE spaces SET deleted_at = NOW(3) WHERE id = ?', [spaceId]);
    await this.rows(`UPDATE conversations c JOIN channels ch ON ch.conversation_id = c.id
      SET c.deleted_at = NOW(3) WHERE ch.space_id = ? AND c.deleted_at IS NULL`, [spaceId]);
    await this.rows(`UPDATE conversation_members m JOIN channels ch ON ch.conversation_id = m.conversation_id
      SET m.left_at = NOW(3) WHERE ch.space_id = ? AND m.left_at IS NULL`, [spaceId]);
  }
}
