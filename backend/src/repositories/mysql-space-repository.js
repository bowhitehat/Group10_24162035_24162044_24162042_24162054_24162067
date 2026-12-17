import { SpaceChanges, publishSpaceChanges } from '../services/space-changes.js';
import { hydrateJoinRequest } from '../services/space-join-state.js';
import { ApiError } from '../utils/api-error.js';

const uniSpaceScope = '(? OR NOT EXISTS (SELECT 1 FROM collaboration_groups g WHERE g.space_id = s.id))';

const spaceFields = 's.id, s.owner_id AS ownerId, s.name, s.description, s.visibility, s.icon_url AS iconUrl';
const roleFields = 'id, name, color_hex AS colorHex, position, permissions, is_default AS isDefault';
const channelFields = 'ch.id, ch.space_id AS spaceId, ch.conversation_id AS conversationId, ch.name, ch.description, ch.type, ch.is_private AS isPrivate, ch.position, ca.category_id AS categoryId';

const effectiveJoinStatus = `CASE WHEN r.status = 'PENDING' AND
  (s.deleted_at IS NOT NULL OR i.id IS NULL OR i.revoked_at IS NOT NULL
   OR r.expires_at <= UTC_TIMESTAMP(3) OR i.expires_at <= UTC_TIMESTAMP(3) OR i.uses >= i.max_uses)
  THEN 'EXPIRED' ELSE r.status END`;
const joinRequestSelect = `SELECT r.id, r.space_id AS spaceId, s.name AS spaceName,
  s.deleted_at IS NOT NULL AS archived, r.applicant_id AS applicantId, u.display_name AS displayName, u.username,
  r.invite_id AS inviteId, i.id IS NOT NULL AS inviteExists, i.revoked_at AS revokedAt,
  i.expires_at AS inviteExpiresAt, i.uses AS inviteUses, i.max_uses AS inviteMaxUses,
  r.policy_version AS policyVersion, r.answers, r.status, r.reviewer_id AS reviewerId,
  reviewer.display_name AS reviewerName, r.review_note AS reviewNote,
  r.created_at AS createdAt, r.expires_at AS expiresAt, r.resolved_at AS resolvedAt,
  EXISTS(SELECT 1 FROM space_members sm WHERE sm.space_id = s.id AND sm.user_id = u.id AND sm.left_at IS NULL
    AND s.deleted_at IS NULL) AS joined
  FROM space_join_requests r JOIN spaces s ON s.id = r.space_id JOIN users u ON u.id = r.applicant_id
  LEFT JOIN space_invites i ON i.id = r.invite_id LEFT JOIN users reviewer ON reviewer.id = r.reviewer_id `;

function mapRole(row) {
  if (row.id == null) return null;
  const permissions = typeof row.permissions === 'string' ? JSON.parse(row.permissions) : row.permissions;
  return { ...row, permissions: permissions ?? {}, isDefault: Boolean(row.isDefault) };
}

export class MySqlSpaceRepository {
  constructor(db, { includeCollaborationGroups = false } = {}) {
    this.db = db;
    this.changes = new SpaceChanges();
    this.publishChange = null;
    this.includeCollaborationGroups = includeCollaborationGroups;
  }

  async transaction(action) {
    const connection = await this.db.getConnection();
    let result, changes;
    try {
      await connection.beginTransaction();
      const tx = new MySqlSpaceRepository(connection, {
        includeCollaborationGroups: this.includeCollaborationGroups,
      });
      result = await action(tx);
      await connection.commit();
      changes = tx.changes;
    } catch (error) {
      await connection.rollback();
      if (error.code === 'ER_DUP_ENTRY') {
        throw new ApiError(409, 'SPACE_NAME_CONFLICT', 'Tên kênh hoặc vai trò đã tồn tại');
      }
      throw error;
    } finally {
      connection.release();
    }
    // Release the writer connection before the publisher rechecks access (also works with pool size 1).
    await publishSpaceChanges(this.publishChange, changes);
    return result;
  }

  async channelConversationIds(spaceId) {
    const rows = await this.rows(
      'SELECT conversation_id AS id FROM channels WHERE space_id = ? AND conversation_id IS NOT NULL', [spaceId],
    );
    return rows.map(({ id }) => Number(id));
  }

  async realtimeMemberIds(spaceId) {
    const rows = await this.rows('SELECT user_id AS userId FROM space_members WHERE space_id = ? AND left_at IS NULL', [spaceId]);
    return rows.map((row) => row.userId);
  }

  async realtimeSessionActive(userId, sessionId) {
    const rows = await this.rows(`SELECT a.id FROM auth_sessions a JOIN users u ON u.id = a.user_id
      WHERE a.id = ? AND a.user_id = ? AND a.revoked_at IS NULL AND a.expires_at > ?
        AND u.account_status = 'ACTIVE' FOR SHARE`, [sessionId, userId, new Date()]);
    return rows.length > 0;
  }

  async rows(sql, values) {
    const [result] = await this.db.execute(sql, values);
    return result;
  }

  async getJoinPolicy(spaceId) {
    const [row] = await this.rows('SELECT enabled, version, questions FROM space_join_policies WHERE space_id = ?', [spaceId]);
    return row ? { enabled: Boolean(row.enabled), version: row.version,
      questions: typeof row.questions === 'string' ? JSON.parse(row.questions) : row.questions }
      : { enabled: false, version: 0, questions: [] };
  }

  setJoinPolicy(spaceId, { enabled, version, questions }) {
    return this.rows(`INSERT INTO space_join_policies (space_id, enabled, version, questions) VALUES (?, ?, ?, ?)
      ON DUPLICATE KEY UPDATE enabled = ?, version = ?, questions = ?`,
    [spaceId, enabled, version, JSON.stringify(questions), enabled, version, JSON.stringify(questions)]);
  }

  async findJoinRequest(id, forUpdate = false, spaceId = null) {
    const [row] = await this.rows(joinRequestSelect + ' WHERE r.id = ? AND (? IS NULL OR r.space_id = ?)' + (forUpdate ? ' FOR UPDATE' : ''), [id, spaceId, spaceId]);
    return row ? hydrateJoinRequest(row) : null;
  }

  async findLatestJoinRequest(spaceId, applicantId, pendingOnly = false) {
    const [row] = await this.rows(joinRequestSelect + ` WHERE r.space_id = ? AND r.applicant_id = ?
      AND (? = FALSE OR r.status = 'PENDING') ORDER BY r.id DESC LIMIT 1 FOR UPDATE`, [spaceId, applicantId, pendingOnly]);
    return row ? hydrateJoinRequest(row) : null;
  }

  async createJoinRequest(spaceId, applicantId, { inviteId, policyVersion, answers, expiresAt }) {
    const row = await this.rows(`INSERT INTO space_join_requests
      (space_id, applicant_id, invite_id, policy_version, answers, expires_at, created_at)
      VALUES (?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(3))`, [spaceId, applicantId, inviteId, policyVersion, JSON.stringify(answers),
      expiresAt.slice(0, 23).replace('T', ' ')]);
    return this.findJoinRequest(row.insertId);
  }

  resolveJoinRequest(id, status, reviewerId = null, reviewNote = '') {
    return this.rows(`UPDATE space_join_requests SET status = ?, reviewer_id = ?, review_note = ?,
      resolved_at = UTC_TIMESTAMP(3) WHERE id = ? AND status = 'PENDING'`, [status, reviewerId, reviewNote, id]);
  }

  completePendingJoinRequests(spaceId, applicantId) {
    return this.rows(`UPDATE space_join_requests SET status = 'SUPERSEDED', resolved_at = UTC_TIMESTAMP(3)
      WHERE space_id = ? AND applicant_id = ? AND status = 'PENDING'`, [spaceId, applicantId]);
  }

  async listJoinRequests({ spaceId = null, applicantId = null, status = 'ALL', before = null } = {}) {
    const rows = await this.rows(joinRequestSelect + ` WHERE (? IS NULL OR r.space_id = ?)
      AND (? IS NULL OR r.applicant_id = ?) AND (? IS NULL OR r.id < ?)
      AND (? = 'ALL' OR ` + effectiveJoinStatus + ` = ?) AND ` + uniSpaceScope + `
      ORDER BY r.id DESC LIMIT 51`, [spaceId, spaceId, applicantId, applicantId, before, before, status, status,
      this.includeCollaborationGroups]);
    return { items: rows.slice(0, 50).map(hydrateJoinRequest), nextBefore: rows.length > 50 ? rows[49].id : null };
  }

  async pendingJoinRequestCount(spaceId) {
    const [row] = await this.rows(`SELECT COUNT(*) AS total FROM space_join_requests r
      JOIN spaces s ON s.id = r.space_id LEFT JOIN space_invites i ON i.id = r.invite_id
      WHERE r.space_id = ? AND ` + effectiveJoinStatus + ` = 'PENDING'`, [spaceId]);
    return Number(row.total);
  }

  lockTemplateOwner(userId) {
    return this.rows('SELECT id FROM users WHERE id = ? FOR UPDATE', [userId]);
  }

  listTemplates(userId, forUpdate = false) {
    return this.rows(`SELECT id, name, description, created_at AS createdAt,
      JSON_LENGTH(configuration, '$.categories') AS categoryCount,
      JSON_LENGTH(configuration, '$.channels') AS channelCount,
      JSON_LENGTH(configuration, '$.roles') AS roleCount
      FROM space_templates WHERE owner_id = ? ORDER BY id DESC LIMIT 50` + (forUpdate ? ' FOR UPDATE' : ''), [userId]);
  }

  async findTemplate(userId, id, forUpdate = false) {
    const [row] = await this.rows(`SELECT id, name, description, configuration, created_at AS createdAt
      FROM space_templates WHERE owner_id = ? AND id = ?` + (forUpdate ? ' FOR UPDATE' : ''), [userId, id]);
    if (!row) return null;
    return { ...row, configuration: typeof row.configuration === 'string'
      ? JSON.parse(row.configuration) : row.configuration };
  }

  async createTemplate(userId, { name, description, configuration }) {
    const row = await this.rows(`INSERT INTO space_templates (owner_id, name, description, configuration)
      VALUES (?, ?, ?, ?)`, [userId, name, description, JSON.stringify(configuration)]);
    return this.findTemplate(userId, row.insertId);
  }

  deleteTemplate(userId, id) {
    return this.rows('DELETE FROM space_templates WHERE owner_id = ? AND id = ?', [userId, id]);
  }

  appendAudit(spaceId, actorId, action, targetId, summary, details) {
    this.changes.audit(spaceId, actorId, action, targetId, details);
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

  async inviteFriendIds(userId, targetId = null) {
    const rows = await this.rows(`SELECT u.id FROM friendships f
      JOIN users u ON u.id = IF(f.user_low_id = ?, f.user_high_id, f.user_low_id)
      JOIN users actor ON actor.id = ? AND actor.account_status = 'ACTIVE'
      WHERE (f.user_low_id = ? OR f.user_high_id = ?) AND u.account_status = 'ACTIVE'
      AND (? IS NULL OR u.id = ?)
      AND NOT EXISTS (SELECT 1 FROM blocked_users b
        WHERE (b.blocker_id = ? AND b.blocked_id = u.id) OR (b.blocker_id = u.id AND b.blocked_id = ?))`,
    [userId, userId, userId, userId, targetId, targetId, userId, userId]);
    return rows.map((row) => row.id);
  }

  async pendingMemberRecipientIds(spaceId) {
    const rows = await this.rows(`SELECT recipient_id AS id FROM space_member_invitations
      WHERE space_id = ? AND status = 'PENDING' AND expires_at > UTC_TIMESTAMP(3)`, [spaceId]);
    return rows.map((row) => row.id);
  }

  async findPendingMemberInvitation(spaceId, recipientId) {
    const rows = await this.rows(`SELECT id FROM space_member_invitations
      WHERE space_id = ? AND recipient_id = ? AND status = 'PENDING' AND expires_at > UTC_TIMESTAMP(3)
      ORDER BY id DESC LIMIT 1 FOR UPDATE`, [spaceId, recipientId]);
    return rows.length ? this.findMemberInvitation(rows[0].id, true) : null;
  }

  async createMemberInvitation(spaceId, inviterId, recipientId, expiresAt) {
    const result = await this.rows(`INSERT INTO space_member_invitations
      (space_id, inviter_id, recipient_id, expires_at, created_at) VALUES (?, ?, ?, ?, UTC_TIMESTAMP(3))`,
    [spaceId, inviterId, recipientId, expiresAt.slice(0, 23).replace('T', ' ')]);
    return this.findMemberInvitation(result.insertId, true);
  }

  async findMemberInvitation(id, forUpdate = false) {
    const rows = await this.rows(`SELECT id, space_id AS spaceId, inviter_id AS inviterId,
      recipient_id AS recipientId, status, expires_at AS expiresAt, created_at AS createdAt,
      responded_at AS respondedAt FROM space_member_invitations WHERE id = ?` + (forUpdate ? ' FOR UPDATE' : ''), [id]);
    return rows.length ? this.mapMemberInvitation(rows[0]) : null;
  }

  mapMemberInvitation(row) {
    const utc = (value) => value == null ? null : value instanceof Date ? value.toISOString()
      : new Date(value.replace(' ', 'T') + 'Z').toISOString();
    return { ...row, expiresAt: utc(row.expiresAt), createdAt: utc(row.createdAt), respondedAt: utc(row.respondedAt) };
  }

  async listMemberInvitations({ spaceId = null, recipientId = null, before = null, pendingOnly = false }) {
    const rows = await this.rows(`SELECT i.id, i.space_id AS spaceId, i.inviter_id AS inviterId,
      i.recipient_id AS recipientId, i.status, i.expires_at AS expiresAt, i.created_at AS createdAt,
      i.responded_at AS respondedAt, s.name AS spaceName, s.description AS spaceDescription,
      COALESCE(u.display_name, 'Thành viên UniSpace') AS inviterName,
      r.display_name AS recipientName, r.username AS recipientUsername
      FROM space_member_invitations i JOIN spaces s ON s.id = i.space_id
      LEFT JOIN users u ON u.id = i.inviter_id JOIN users r ON r.id = i.recipient_id
      WHERE s.deleted_at IS NULL AND ${uniSpaceScope}
      AND (? IS NULL OR i.space_id = ?) AND (? IS NULL OR i.recipient_id = ?)
      AND (? IS NULL OR i.id < ?)
      AND (? = FALSE OR (i.status = 'PENDING' AND i.expires_at > UTC_TIMESTAMP(3)))
      ORDER BY i.id DESC LIMIT 51`,
    [this.includeCollaborationGroups, spaceId, spaceId, recipientId, recipientId, before, before, pendingOnly]);
    const items = rows.slice(0, 50).map((row) => {
      const item = this.mapMemberInvitation(row);
      if (item.status === 'PENDING' && Date.parse(item.expiresAt) <= Date.now()) item.status = 'EXPIRED';
      return item;
    });
    return { items, nextBefore: rows.length > 50 ? items.at(-1).id : null };
  }

  resolveMemberInvitation(id, status) {
    return this.rows(`UPDATE space_member_invitations SET status = ?, responded_at = UTC_TIMESTAMP(3)
      WHERE id = ? AND status = 'PENDING'`, [status, id]);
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
    const [row] = await this.rows(`SELECT id, space_id AS spaceId, expires_at AS expiresAt,
      revoked_at AS revokedAt, uses, max_uses AS maxUses FROM space_invites WHERE space_id = ? AND id = ? FOR UPDATE`,
    [spaceId, inviteId]);
    return row ? this.mapInvite(row) : null;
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
    return { id: result.insertId, ownerId, name, description, visibility: 'INVITE_ONLY', iconUrl: null };
  }

  setSpaceIcon(spaceId, iconUrl) {
    return this.rows('UPDATE spaces SET icon_url = ? WHERE id = ?', [iconUrl, spaceId]);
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

  async createRole(spaceId, { name, position, permissions, isDefault, colorHex = null }) {
    const result = await this.rows(`INSERT INTO space_roles (space_id, name, color_hex, position, permissions, is_default)
      VALUES (?, ?, ?, ?, ?, ?)`, [spaceId, name, colorHex, position, JSON.stringify(permissions), isDefault]);
    return { id: result.insertId, name, colorHex, position, permissions, isDefault };
  }

  updateRole(spaceId, roleId, { name, permissions, colorHex = null }) {
    return this.rows('UPDATE space_roles SET name = ?, color_hex = ?, permissions = ? WHERE space_id = ? AND id = ?',
      [name, colorHex, JSON.stringify(permissions), spaceId, roleId]);
  }

  updateRolePosition(spaceId, roleId, position) {
    return this.rows('UPDATE space_roles SET position = ? WHERE space_id = ? AND id = ?', [position, spaceId, roleId]);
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
      r.id, r.name, r.color_hex AS colorHex, r.position, r.permissions, r.is_default AS isDefault
      FROM space_members m JOIN users u ON u.id = m.user_id
      LEFT JOIN space_roles r ON r.id = m.role_id AND r.space_id = m.space_id
      WHERE m.space_id = ? AND m.left_at IS NULL
      ORDER BY r.position DESC, u.id`, [spaceId]);
    return rows.map(({ userId, username, displayName, ...role }) => ({
      userId, username, displayName, role: mapRole(role),
    }));
  }

  setMember(spaceId, userId, roleId) {
    this.changes.record(spaceId, { access: [userId] });
    return this.rows(`INSERT INTO space_members (space_id, user_id, role_id) VALUES (?, ?, ?)
      ON DUPLICATE KEY UPDATE role_id = ?, joined_at = IF(left_at IS NULL, joined_at, NOW(3)), left_at = NULL`,
    [spaceId, userId, roleId, roleId]);
  }

  removeMember(spaceId, userId) {
    this.changes.record(spaceId, { access: [userId] });
    return this.rows('UPDATE space_members SET left_at = NOW(3) WHERE space_id = ? AND user_id = ?',
      [spaceId, userId]);
  }

  listCategories(spaceId) {
    return this.rows('SELECT id, name, position FROM channel_categories WHERE space_id = ? ORDER BY position, id', [spaceId]);
  }

  async createCategory(spaceId, { name, position }) {
    const result = await this.rows('INSERT INTO channel_categories (space_id, name, position) VALUES (?, ?, ?)',
      [spaceId, name, position]);
    return { id: result.insertId, name, position };
  }

  renameCategory(spaceId, categoryId, name) {
    return this.rows('UPDATE channel_categories SET name = ? WHERE space_id = ? AND id = ?', [name, spaceId, categoryId]);
  }

  deleteCategory(spaceId, categoryId) {
    return this.rows('DELETE FROM channel_categories WHERE space_id = ? AND id = ?', [spaceId, categoryId]);
  }

  setCategoryPosition(spaceId, categoryId, position) {
    return this.rows('UPDATE channel_categories SET position = ? WHERE space_id = ? AND id = ?', [position, spaceId, categoryId]);
  }

  async setChannelCategory(spaceId, channelId, categoryId, position) {
    if (categoryId == null) await this.rows('DELETE FROM channel_category_assignments WHERE channel_id = ?', [channelId]);
    else await this.rows(`INSERT INTO channel_category_assignments (channel_id, category_id) VALUES (?, ?)
      ON DUPLICATE KEY UPDATE category_id = ?`, [channelId, categoryId, categoryId]);
    await this.setChannelPosition(spaceId, channelId, position);
  }

  setChannelPosition(spaceId, channelId, position) {
    return this.rows('UPDATE channels SET position = ? WHERE space_id = ? AND id = ?', [position, spaceId, channelId]);
  }

  async listChannels(spaceId, { includeArchived = false } = {}) {
    const channels = await this.rows(`SELECT ${channelFields} FROM channels ch
      LEFT JOIN channel_category_assignments ca ON ca.channel_id = ch.id
      JOIN conversations c ON c.id = ch.conversation_id
      WHERE ch.space_id = ? AND (c.deleted_at IS NULL OR ?)
        AND c.type = 'GROUP' AND ch.type IN ('TEXT', 'ANNOUNCEMENT')
      ORDER BY ch.position, ch.id`, [spaceId, includeArchived]);
    return Promise.all(channels.map((channel) => this.withChannelAccess(channel)));
  }

  async listArchivedChannels(spaceId) {
    const channels = await this.rows(`SELECT ${channelFields} FROM channels ch
      LEFT JOIN channel_category_assignments ca ON ca.channel_id = ch.id
      JOIN conversations c ON c.id = ch.conversation_id
      WHERE ch.space_id = ? AND c.deleted_at IS NOT NULL
        AND c.type = 'GROUP' AND ch.type IN ('TEXT', 'ANNOUNCEMENT')
      ORDER BY ch.position, ch.id`, [spaceId]);
    return Promise.all(channels.map((channel) => this.withChannelAccess(channel)));
  }

  async withChannelAccess(channel) {
    const [policy] = await this.rows('SELECT default_access AS defaultAccess FROM channel_access_policies WHERE channel_id = ?', [channel.id]);
    const rules = await this.rows(`SELECT IF(user_id IS NULL, 'ROLE', 'USER') AS subjectType,
      COALESCE(user_id, role_id) AS subjectId, access FROM channel_access_rules WHERE channel_id = ? ORDER BY id`, [channel.id]);
    return { ...channel, isPrivate: Boolean(channel.isPrivate), defaultAccess: policy?.defaultAccess ?? 'WRITE', rules };
  }

  async setChannelAccess(channelId, input) {
    await this.rows('UPDATE channels SET is_private = ? WHERE id = ?', [input.isPrivate, channelId]);
    await this.rows(`INSERT INTO channel_access_policies (channel_id, default_access) VALUES (?, ?)
      ON DUPLICATE KEY UPDATE default_access = ?`, [channelId, input.defaultAccess, input.defaultAccess]);
    await this.rows('DELETE FROM channel_access_rules WHERE channel_id = ?', [channelId]);
    for (const rule of input.rules) await this.rows(
      'INSERT INTO channel_access_rules (channel_id, role_id, user_id, access) VALUES (?, ?, ?, ?)',
      [channelId, rule.subjectType === 'ROLE' ? rule.subjectId : null,
        rule.subjectType === 'USER' ? rule.subjectId : null, rule.access]);
  }

  removeConversationMember(conversationId, userId) {
    return this.rows('UPDATE conversation_members SET left_at = NOW(3) WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL',
      [conversationId, userId]);
  }

  clearChannelUserRules(spaceId, userId) {
    return this.rows(`DELETE r FROM channel_access_rules r JOIN channels ch ON ch.id = r.channel_id
      WHERE ch.space_id = ? AND r.user_id = ?`, [spaceId, userId]);
  }

  async createChannel(spaceId, userId, { name, description, type = 'TEXT' }) {
    const conversation = await this.rows(
      "INSERT INTO conversations (type, title, created_by) VALUES ('GROUP', ?, ?)", [name, userId],
    );
    const conversationId = conversation.insertId;
    const channel = await this.rows(`INSERT INTO channels (space_id, conversation_id, name, description, created_by, type)
      VALUES (?, ?, ?, ?, ?, ?)`, [spaceId, conversationId, name, description, userId, type]);
    return { id: channel.insertId, spaceId, conversationId, name, description, type };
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
