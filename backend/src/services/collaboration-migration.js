import { assert } from '../utils/api-error.js';

const roles = [
  { name: 'Owner', position: 100, permissions: { manageChannels: true, manageMembers: true }, isDefault: false },
  { name: 'Admin', position: 50, permissions: { manageChannels: true, manageMembers: true }, isDefault: false },
  { name: 'Member', position: 0, permissions: { manageChannels: false, manageMembers: false }, isDefault: true },
];

// The caller holds the spaces row lock. Existing role assignments and IDs are preserved.
export async function backfillGroupRoles(db, spaceId, conversationId, ownerId) {
  const [existing] = await db.execute('SELECT name FROM space_roles WHERE space_id = ?', [spaceId]);
  const existingNames = new Set(existing.map(({ name }) => name.toLowerCase()));
  const legacyWithoutRoles = existingNames.size === 0;
  for (const role of roles) {
    if (existingNames.has(role.name.toLowerCase())) continue;
    await db.execute(
      'INSERT INTO space_roles (space_id, name, position, permissions, is_default) VALUES (?, ?, ?, ?, ?)',
      [spaceId, role.name, role.position, JSON.stringify(role.permissions), role.isDefault],
    );
  }
  await db.execute(
    `UPDATE space_members sm
     LEFT JOIN conversation_members cm ON cm.conversation_id = ? AND cm.user_id = sm.user_id
     JOIN space_roles r ON r.space_id = sm.space_id AND r.name =
       CASE WHEN sm.user_id = ? THEN 'Owner'
         WHEN ? AND cm.role = 'ADMIN' AND cm.left_at IS NULL THEN 'Admin' ELSE 'Member' END
     SET sm.role_id = r.id WHERE sm.space_id = ? AND sm.role_id IS NULL`,
    [conversationId, ownerId, legacyWithoutRoles, spaceId],
  );
}

export async function migrateCollaborationRoles(pool) {
  const db = await pool.getConnection();
  try {
    await db.beginTransaction();
    const [groups] = await db.execute(
      `SELECT s.id, s.owner_id AS ownerId, ch.conversation_id AS conversationId,
              ch.space_id AS channelSpaceId
       FROM spaces s JOIN collaboration_groups g ON g.space_id = s.id
       LEFT JOIN channels ch ON ch.id = g.channel_id ORDER BY s.id FOR UPDATE`,
    );
    for (const group of groups) {
      assert(group.channelSpaceId === group.id && group.conversationId != null,
        409, 'INVALID_COLLABORATION_CHANNEL', 'Mapping kênh không thuộc đúng UniSpace');
      await backfillGroupRoles(db, group.id, group.conversationId, group.ownerId);
    }
    await db.commit();
    return { groups: groups.length };
  } catch (error) {
    await db.rollback();
    throw error;
  } finally {
    db.release();
  }
}
