import { historySql } from '../services/history-pin-service.js';
import { conversationAccess, archivedChannelAccess } from '../services/channel-access.js';
import { assert } from '../utils/api-error.js';
import { MySqlSpaceRepository } from './mysql-space-repository.js';
import { backfillGroupRoles } from '../services/collaboration-migration.js';

const memberRole = `CASE WHEN s.owner_id = sm.user_id THEN 'OWNER'
  WHEN BINARY r.name = 'Admin' THEN 'ADMIN' ELSE 'MEMBER' END`;
const groupFields = `s.id, s.name, s.owner_id AS ownerId, ch.id AS channelId,
  ch.space_id AS channelSpaceId, c.id AS conversationId, ${memberRole} AS role,
  (g.space_id IS NOT NULL) AS enabled,
  (c.type = 'GROUP' AND c.deleted_at IS NULL AND ch.type IN ('TEXT', 'ANNOUNCEMENT')
     ) AS channelAvailable`;
const groupMembership = `
  FROM spaces s
  JOIN space_members sm ON sm.space_id = s.id AND sm.left_at IS NULL
  LEFT JOIN space_roles r ON r.id = sm.role_id AND r.space_id = s.id
  LEFT JOIN collaboration_groups g ON g.space_id = s.id
  LEFT JOIN channels ch ON ch.id = g.channel_id AND ch.space_id = s.id
  LEFT JOIN conversations c ON c.id = ch.conversation_id
`;
const pollStatus = `CASE WHEN p.status = 'OPEN' AND p.closes_at <= CURRENT_TIMESTAMP(3)
  THEN 'CLOSED' ELSE p.status END`;

function canManage(group) {
  return group.role === 'OWNER' || group.role === 'ADMIN';
}

const taskDateFormatter = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Ho_Chi_Minh', year: 'numeric', month: '2-digit', day: '2-digit',
});

function validateTaskDueDate(dueDate, previousDate = null) {
  if (dueDate === null || dueDate === previousDate) return;
  const parts = Object.fromEntries(taskDateFormatter.formatToParts().map(({ type, value }) => [type, value]));
  const today = `${parts.year}-${parts.month}-${parts.day}`;
  assert(dueDate >= today, 422, 'TASK_DUE_DATE_IN_PAST', 'Hạn công việc phải từ hôm nay trở đi');
}

export class CollaborationRepository {
  constructor(pool, {
    unispaceEnabled = false,
    notificationService = null,
    spaceRepository = (db) => new MySqlSpaceRepository(db, { includeCollaborationGroups: unispaceEnabled }),
  } = {}) {
    this.pool = pool;
    this.notificationService = notificationService;
    this.unispaceEnabled = unispaceEnabled;
    this.spaceRepository = spaceRepository;
    this.publishChange = null;
  }

  capabilities() {
    return { unispaceEnabled: this.unispaceEnabled, realtimeEnabled: Boolean(this.publishChange) };
  }

  async transaction(action) {
    const db = await this.pool.getConnection();
    try {
      await db.beginTransaction();
      const result = await action(db);
      await db.commit();
      return result;
    } catch (error) {
      await db.rollback();
      throw error;
    } finally {
      db.release();
    }
  }

  async listGroups(userId) {
    const [groups] = await this.pool.execute(
      `SELECT ${groupFields} ${groupMembership}
       WHERE sm.user_id = ? AND s.deleted_at IS NULL AND (g.space_id IS NOT NULL OR ?)
       ORDER BY s.name, s.id`, [userId, this.unispaceEnabled],
    );
    const visible = [];
    for (const group of groups) {
      try {
        if (group.enabled) {
          if (group.channelAvailable) await conversationAccess(this.pool, group.conversationId, userId);
          else await archivedChannelAccess(this.pool, group.channelId, userId);
        }
        visible.push(group);
      } catch (error) { if (error.status !== 403 && error.statusCode !== 403) throw error; }
    }
    return visible.map((group) => ({
      ...group, enabled: Boolean(group.enabled),
      canEnable: this.unispaceEnabled && !group.enabled && canManage(group),
    }));
  }

  async createGroup(userId, name) {
    this.requireLegacyManagement();
    return this.transaction(async (db) => {
      const [{ insertId: spaceId }] = await db.execute(
        "INSERT INTO spaces (owner_id, name, visibility) VALUES (?, ?, 'PRIVATE')", [userId, name],
      );
      const [{ insertId: conversationId }] = await db.execute(
        "INSERT INTO conversations (type, title, created_by) VALUES ('GROUP', ?, ?)", [name, userId],
      );
      const [{ insertId: channelId }] = await db.execute(
        "INSERT INTO channels (space_id, conversation_id, name, created_by) VALUES (?, ?, 'chung', ?)",
        [spaceId, conversationId, userId],
      );
      await db.execute('INSERT INTO collaboration_groups (space_id, channel_id) VALUES (?, ?)', [spaceId, channelId]);
      await db.execute('INSERT INTO space_members (space_id, user_id) VALUES (?, ?)', [spaceId, userId]);
      await db.execute(
        "INSERT INTO conversation_members (conversation_id, user_id, role) VALUES (?, ?, 'OWNER')",
        [conversationId, userId],
      );
      await backfillGroupRoles(db, spaceId, conversationId, userId);
      return { id: spaceId, name, conversationId, channelId };
    });
  }

  async inGroup(id, userId, action, allowUnmapped = false) {
    let change;
    const assignments = [];
    const result = await this.transaction(async (db) => {
      await db.execute('SELECT id FROM spaces WHERE id = ? FOR UPDATE', [id]);
      const [[group]] = await db.execute(
        `SELECT ${groupFields} ${groupMembership}
         WHERE s.id = ? AND sm.user_id = ? AND s.deleted_at IS NULL`, [id, userId],
      );
      assert(group && (group.enabled || this.unispaceEnabled), 404, 'GROUP_NOT_FOUND', 'Không tìm thấy nhóm cộng tác');
      assert(group.enabled || allowUnmapped, 409, 'COLLABORATION_NOT_ENABLED', 'Owner hoặc Admin cần bật Cộng tác cho UniSpace');
      if (group.enabled) {
        assert(group.channelSpaceId === id, 409, 'INVALID_COLLABORATION_CHANNEL', 'Mapping kênh không thuộc đúng UniSpace');
        if (this.unispaceEnabled && !allowUnmapped) await this.requireTv3Visibility(db, id, userId);
      }
      group.canWrite = true;
      if (group.enabled) {
        group.canWrite = (group.channelAvailable
          ? await conversationAccess(db, group.conversationId, userId)
          : await archivedChannelAccess(db, group.channelId, userId)).canSend;
      }
      return action(db, group, (type, resourceId, assignment) => {
        change = { type, spaceId: id, resourceId };
        if (assignment) assignments.push({ ...assignment, taskId: resourceId, spaceId: id });
      });
    });
    for (const assignment of assignments) {
      if (!this.notificationService || !assignment.assigneeId || assignment.assigneeId === userId) continue;
      try {
        await this.notificationService.notify(assignment.assigneeId, {
          type: 'TASK_ASSIGNED', title: 'Bạn được giao công việc',
          body: assignment.title,
          data: { spaceId: String(assignment.spaceId), taskId: String(assignment.taskId) },
        });
      } catch (error) { console.warn('Could not notify task assignment:', error.message); }
    }
    if (change && this.publishChange) {
      try {
        await this.publishChange({ ...change, timestamp: new Date().toISOString() });
      } catch {
        // The write already committed. Clients can recover through REST.
        console.warn('Could not publish collaboration change', change.type);
      }
    }
    return result;
  }

  withRealtimeAccess(spaceId, userId, action) {
    return this.inGroup(spaceId, userId, (db) => action(db));
  }

  requireLegacyManagement() {
    assert(!this.unispaceEnabled, 409, 'GROUP_MANAGED_BY_UNISPACE', 'Quản lý nhóm và thành viên trong UniSpace');
  }

  async requireTv3Visibility(db, id, userId, checkList = false) {
    const spaces = this.spaceRepository(db);
    const detail = await spaces.findSpaceForUpdate(id);
    const visible = detail && (!checkList || (await spaces.list(userId)).some((space) => space.id === id));
    assert(visible, 503, 'TV3_COMPATIBILITY_REQUIRED', 'UniSpace cần cập nhật khả năng hiển thị nhóm đã bật Cộng tác');
  }

  async enable(id, userId) {
    assert(this.unispaceEnabled, 503, 'UNISPACE_INTEGRATION_DISABLED', 'Tích hợp UniSpace đang chờ bật');
    return this.inGroup(id, userId, async (db, group) => {
      assert(canManage(group), 403, 'GROUP_ADMIN_REQUIRED', 'Chỉ Owner hoặc Admin được bật Cộng tác');
      if (!group.enabled) {
        const [[channel]] = await db.execute(
          `SELECT ch.id FROM channels ch JOIN conversations c ON c.id = ch.conversation_id
           WHERE ch.space_id = ? AND ch.type IN ('TEXT', 'ANNOUNCEMENT')
             AND ch.is_private = FALSE AND c.type = 'GROUP' AND c.deleted_at IS NULL
           ORDER BY (ch.name = 'chung') DESC, ch.position, ch.id LIMIT 1`, [id],
        );
        assert(channel, 409, 'NO_ACTIVE_CHANNEL', 'UniSpace cần có kênh chữ đang hoạt động');
        await db.execute('INSERT INTO collaboration_groups (space_id, channel_id) VALUES (?, ?)', [id, channel.id]);
      }
      // Roll back the mapping if TV3 cannot open or list the shared space.
      await this.requireTv3Visibility(db, id, userId, true);
      return { id, enabled: true };
    }, true);
  }

  async getGroup(id, userId) {
    return this.inGroup(id, userId, async (db, group) => {
      const [members] = await db.execute(
        `SELECT u.id, u.display_name AS displayName, ${memberRole} AS role
         FROM spaces s JOIN space_members sm ON sm.space_id = s.id
         LEFT JOIN space_roles r ON r.id = sm.role_id AND r.space_id = s.id
         JOIN users u ON u.id = sm.user_id
         WHERE sm.space_id = ? AND sm.left_at IS NULL
         ORDER BY FIELD(role, 'OWNER', 'ADMIN', 'MEMBER'), u.display_name, u.id`, [id],
      );
      const [pollRows] = await db.execute(
        `SELECT p.id, p.question, ${pollStatus} AS status, p.creator_id AS creatorId,
                o.id AS optionId, o.label, COUNT(v.user_id) AS votes,
                MAX(CASE WHEN v.user_id = ? THEN 1 ELSE 0 END) AS selected
         FROM polls p JOIN poll_options o ON o.poll_id = p.id
         LEFT JOIN poll_votes v ON v.option_id = o.id AND v.poll_id = p.id
         WHERE p.channel_id = ?
         GROUP BY p.id, p.question, p.status, p.closes_at, p.creator_id, o.id, o.label, o.position
         ORDER BY p.id DESC, o.position`, [userId, group.channelId],
      );
      const polls = new Map();
      for (const row of pollRows) {
        if (!polls.has(row.id)) {
          polls.set(row.id, {
            id: row.id, question: row.question, status: row.status,
            canClose: group.canWrite && row.status === 'OPEN' && (canManage(group) || row.creatorId === userId),
            options: [],
          });
        }
        polls.get(row.id).options.push({
          id: row.optionId, label: row.label, votes: Number(row.votes), selected: Boolean(Number(row.selected)),
        });
      }
      const sourceId = this.unispaceEnabled ? ', src.message_id AS sourceMessageId' : '';
      const sourceJoin = this.unispaceEnabled ? 'LEFT JOIN task_message_sources src ON src.task_id = t.id' : '';
      const [tasks] = await db.execute(
        `SELECT t.id, t.title, t.description, t.status, t.creator_id AS creatorId,
                DATE_FORMAT(t.due_at, '%Y-%m-%d') AS dueDate, a.user_id AS assigneeId,
                u.display_name AS assigneeName ${sourceId}
         FROM tasks t LEFT JOIN task_assignees a ON a.task_id = t.id
         LEFT JOIN users u ON u.id = a.user_id
         ${sourceJoin}
         WHERE t.space_id = ? AND t.channel_id IS NULL ORDER BY t.id DESC`, [id],
      );
      return {
        ...group, userId, enabled: true, channelAvailable: Boolean(group.channelAvailable), canManage: canManage(group),
        canCreatePoll: group.canWrite && (!this.unispaceEnabled || canManage(group)) && Boolean(group.channelAvailable),
        canCreateTask: group.canWrite && (!this.unispaceEnabled || canManage(group)), legacyManagement: !this.unispaceEnabled,
        members, polls: [...polls.values()],
        tasks: tasks.map((task) => {
          const canEdit = group.canWrite && (canManage(group) || task.creatorId === userId);
          return {
            ...task, canEdit,
            canUpdateStatus: group.canWrite && (canEdit || (task.assigneeId === userId && task.status !== 'CANCELED')),
          };
        }),
      };
    });
  }

  async renameGroup(id, userId, name) {
    return this.inGroup(id, userId, async (db, group) => {
      this.requireLegacyManagement();
      assert(canManage(group), 403, 'GROUP_ADMIN_REQUIRED', 'Bạn không có quyền đổi tên nhóm');
      await db.execute('UPDATE spaces SET name = ? WHERE id = ?', [name, id]);
      await db.execute('UPDATE conversations SET title = ? WHERE id = ?', [name, group.conversationId]);
      return { id, name };
    });
  }

  async addMember(id, userId, memberId) {
    return this.inGroup(id, userId, async (db, group) => {
      this.requireLegacyManagement();
      assert(canManage(group), 403, 'GROUP_ADMIN_REQUIRED', 'Bạn không có quyền thêm thành viên');
      const [[friend]] = await db.execute(
        `SELECT u.id FROM v_friend_list f JOIN users u ON u.id = f.friend_user_id
         WHERE f.owner_user_id = ? AND u.id = ? AND u.account_status = 'ACTIVE'
           AND NOT EXISTS (SELECT 1 FROM blocked_users b
             WHERE (b.blocker_id = ? AND b.blocked_id = u.id)
                OR (b.blocker_id = u.id AND b.blocked_id = ?))`, [userId, memberId, userId, userId],
      );
      assert(friend, 422, 'FRIEND_REQUIRED', 'Chỉ có thể thêm bạn bè đang hoạt động');
      const [[role]] = await db.execute("SELECT id FROM space_roles WHERE space_id = ? AND name = 'Member'", [id]);
      assert(role, 409, 'COLLABORATION_MIGRATION_REQUIRED', 'Cần chạy migration vai trò Cộng tác');
      await db.execute(
        `INSERT INTO space_members (space_id, user_id, role_id) VALUES (?, ?, ?)
         ON DUPLICATE KEY UPDATE joined_at = IF(left_at IS NULL, joined_at, CURRENT_TIMESTAMP(3)), left_at = NULL`,
        [id, memberId, role.id],
      );
      await db.execute(
        `INSERT INTO conversation_members (conversation_id, user_id) VALUES (?, ?)
         ON DUPLICATE KEY UPDATE role = IF(left_at IS NULL, role, 'MEMBER'),
         joined_at = IF(left_at IS NULL, joined_at, CURRENT_TIMESTAMP(3)), left_at = NULL`,
        [group.conversationId, memberId],
      );
      return { userId: memberId };
    });
  }

  async removeMember(id, userId, memberId) {
    return this.inGroup(id, userId, async (db, group) => {
      this.requireLegacyManagement();
      const [[member]] = await db.execute(
        `SELECT ${memberRole} AS role FROM spaces s JOIN space_members sm ON sm.space_id = s.id
         LEFT JOIN space_roles r ON r.id = sm.role_id AND r.space_id = s.id
         WHERE s.id = ? AND sm.user_id = ? AND sm.left_at IS NULL`, [id, memberId],
      );
      assert(member, 404, 'MEMBER_NOT_FOUND', 'Không tìm thấy thành viên');
      const mayRemove = memberId !== group.ownerId && member.role !== 'OWNER'
        && (memberId === userId || group.role === 'OWNER' || (group.role === 'ADMIN' && member.role === 'MEMBER'));
      assert(mayRemove, 403, 'CANNOT_REMOVE_MEMBER', 'Bạn không có quyền xóa thành viên này');
      await db.execute('UPDATE space_members SET left_at = CURRENT_TIMESTAMP(3) WHERE space_id = ? AND user_id = ?', [id, memberId]);
      await db.execute(
        'UPDATE conversation_members SET left_at = CURRENT_TIMESTAMP(3) WHERE conversation_id = ? AND user_id = ?',
        [group.conversationId, memberId],
      );
      return { removed: true };
    });
  }

  async createPoll(id, userId, { question, options, requestId }) {
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      assert(!this.unispaceEnabled || canManage(group), 403, 'GROUP_ADMIN_REQUIRED', 'Chỉ Owner hoặc Admin được tạo bình chọn');
      this.requirePollChannel(group);
      const priorId = await this.findCreateRequest(db, id, userId, 'POLL', requestId);
      if (priorId != null) return { id: priorId };
      const [{ insertId }] = await db.execute(
        'INSERT INTO polls (creator_id, conversation_id, channel_id, question) VALUES (?, ?, ?, ?)',
        [userId, group.conversationId, group.channelId, question],
      );
      for (const [position, label] of options.entries()) {
        await db.execute('INSERT INTO poll_options (poll_id, label, position) VALUES (?, ?, ?)', [insertId, label, position]);
      }
      await this.rememberCreateRequest(db, id, userId, 'POLL', requestId, insertId);
      changed('poll_created', insertId);
      return { id: insertId };
    });
  }

  async vote(id, userId, pollId, optionId) {
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      this.requirePollChannel(group);
      const poll = await this.findPoll(db, group, pollId);
      assert(poll.status !== 'CANCELED', 409, 'POLL_CANCELED', 'Bình chọn đã bị hủy');
      assert(poll.status === 'OPEN', 409, 'POLL_CLOSED', 'Bình chọn đã đóng');
      const [[option]] = await db.execute('SELECT id FROM poll_options WHERE poll_id = ? AND id = ?', [pollId, optionId]);
      assert(option, 422, 'INVALID_POLL_OPTION', 'Lựa chọn không thuộc bình chọn');
      const [previous] = await db.execute(
        'SELECT option_id AS optionId FROM poll_votes WHERE poll_id = ? AND user_id = ?', [pollId, userId],
      );
      if (previous.length === 1 && previous[0].optionId === optionId) return { optionId };
      await db.execute('DELETE FROM poll_votes WHERE poll_id = ? AND user_id = ? AND option_id <> ?',
        [pollId, userId, optionId]);
      await db.execute(
        `INSERT INTO poll_votes (poll_id, option_id, user_id) VALUES (?, ?, ?)
         ON DUPLICATE KEY UPDATE created_at = created_at`, [pollId, optionId, userId],
      );
      changed('poll_updated', pollId);
      return { optionId };
    });
  }

  async closePoll(id, userId, pollId) {
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      const poll = await this.findPoll(db, group, pollId);
      assert(canManage(group) || poll.creatorId === userId, 403, 'POLL_OWNER_REQUIRED', 'Bạn không có quyền đóng bình chọn');
      assert(poll.status !== 'CANCELED', 409, 'POLL_CANCELED', 'Bình chọn đã bị hủy');
      await db.execute("UPDATE polls SET status = 'CLOSED' WHERE id = ?", [pollId]);
      if (poll.status === 'OPEN') changed('poll_closed', pollId);
      return { status: 'CLOSED' };
    });
  }

  async findPoll(db, group, pollId) {
    const [[poll]] = await db.execute(
      `SELECT p.creator_id AS creatorId, ${pollStatus} AS status
       FROM polls p WHERE p.id = ? AND p.channel_id = ? FOR UPDATE`, [pollId, group.channelId],
    );
    assert(poll, 404, 'POLL_NOT_FOUND', 'Không tìm thấy bình chọn');
    return poll;
  }

  async createTask(id, userId, { requestId, ...task }) {
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      assert(!this.unispaceEnabled || canManage(group), 403, 'GROUP_ADMIN_REQUIRED', 'Chỉ Owner hoặc Admin được tạo công việc');
      const priorId = await this.findCreateRequest(db, id, userId, 'TASK', requestId);
      if (priorId != null) return { id: priorId };
      const taskResult = await this.insertTask(db, group, userId, task, changed);
      await this.rememberCreateRequest(db, id, userId, 'TASK', requestId, taskResult.id);
      return taskResult;
    });
  }

  async insertTask(db, group, userId, task, changed = () => {}) {
    validateTaskDueDate(task.dueDate);
    await this.validateAssignee(db, group, task.assigneeId);
    const [{ insertId }] = await db.execute(
      'INSERT INTO tasks (space_id, creator_id, title, description, due_at) VALUES (?, ?, ?, ?, ?)',
      [group.id, userId, task.title, task.description, task.dueDate],
    );
    await this.assignTask(db, insertId, userId, task.assigneeId);
    changed('task_created', insertId, { assigneeId: task.assigneeId, title: task.title });
    return { id: insertId };
  }

  requireSmartAction() {
    assert(this.unispaceEnabled, 503, 'UNISPACE_INTEGRATION_DISABLED', 'Smart Action cần UniSpace đã bật Cộng tác');
  }

  async findSourceMessage(db, spaceId, userId, messageId) {
    const [[message]] = await db.execute(
      `SELECT m.id, m.content, m.conversation_id AS conversationId, ch.name AS channelName
       FROM messages m
       JOIN conversations c ON c.id = m.conversation_id AND c.type = 'GROUP' AND c.deleted_at IS NULL
       JOIN channels ch ON ch.conversation_id = c.id AND ch.space_id = ?
         AND ch.is_private = FALSE AND ch.type IN ('TEXT', 'ANNOUNCEMENT')
       JOIN conversation_members cm ON cm.conversation_id = c.id AND cm.user_id = ? AND cm.left_at IS NULL
       WHERE m.id = ? AND ${historySql()} AND m.type = 'TEXT' AND m.deleted_at IS NULL AND m.content IS NOT NULL
       FOR SHARE`, [spaceId, userId, messageId],
    );
    assert(message && message.content.trim(), 404, 'SOURCE_MESSAGE_NOT_FOUND', 'Không tìm thấy tin nhắn văn bản trong kênh bạn có thể đọc');
    await conversationAccess(db, message.conversationId, userId);
    return message;
  }

  async getSourceMessage(id, userId, messageId) {
    this.requireSmartAction();
    return this.inGroup(id, userId, (db) => this.findSourceMessage(db, id, userId, messageId));
  }

  async createTaskFromMessage(id, userId, { messageId, requestId, ...task }) {
    this.requireSmartAction();
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      assert(canManage(group), 403, 'GROUP_ADMIN_REQUIRED', 'Chỉ Owner hoặc Admin được tạo công việc');
      await this.findSourceMessage(db, id, userId, messageId);
      const [[existing]] = await db.execute(
        `SELECT task_id AS taskId, message_id AS messageId FROM task_message_sources
         WHERE space_id = ? AND creator_id = ? AND request_id = ?`, [id, userId, requestId],
      );
      if (existing) {
        assert(existing.messageId === messageId, 409, 'REQUEST_ID_CONFLICT', 'Mã yêu cầu đã dùng cho tin nhắn khác');
        return { id: existing.taskId, sourceMessageId: messageId };
      }
      const created = await this.insertTask(db, group, userId, task, changed);
      await db.execute(
        `INSERT INTO task_message_sources (task_id, message_id, space_id, creator_id, request_id)
         VALUES (?, ?, ?, ?, ?)`, [created.id, messageId, id, userId, requestId],
      );
      return { ...created, sourceMessageId: messageId };
    });
  }

  async editTask(id, userId, taskId, task) {
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      const current = await this.findTask(db, id, taskId);
      assert(canManage(group) || current.creatorId === userId, 403, 'TASK_OWNER_REQUIRED', 'Bạn không có quyền sửa công việc');
      validateTaskDueDate(task.dueDate, current.dueDate);
      await this.validateAssignee(db, group, task.assigneeId);
      const [assignees] = await db.execute('SELECT user_id AS id FROM task_assignees WHERE task_id = ?', [taskId]);
      const unchangedAssignee = task.assigneeId === null ? assignees.length === 0
        : assignees.length === 1 && assignees[0].id === task.assigneeId;
      if (unchangedAssignee && current.title === task.title && current.description === task.description
          && current.dueDate === task.dueDate) return { id: taskId };
      await db.execute('UPDATE tasks SET title = ?, description = ?, due_at = ? WHERE id = ?',
        [task.title, task.description, task.dueDate, taskId]);
      await db.execute('DELETE FROM task_assignees WHERE task_id = ? AND NOT (user_id <=> ?)',
        [taskId, task.assigneeId]);
      await this.assignTask(db, taskId, userId, task.assigneeId);
      changed('task_updated', taskId, unchangedAssignee ? null : { assigneeId: task.assigneeId, title: task.title });
      return { id: taskId };
    });
  }

  async setTaskStatus(id, userId, taskId, status) {
    return this.inGroup(id, userId, async (db, group, changed) => {
      assert(group.canWrite, 403, 'CHANNEL_READ_ONLY', 'Kênh Cộng tác chỉ đọc');
      const task = await this.findTask(db, id, taskId);
      const [[assignment]] = await db.execute(
        'SELECT user_id FROM task_assignees WHERE task_id = ? AND user_id = ?', [taskId, userId],
      );
      const canEdit = group.canWrite && (canManage(group) || task.creatorId === userId);
      assert(canEdit || (assignment && task.status !== 'CANCELED' && status !== 'CANCELED'),
        403, 'TASK_UPDATE_FORBIDDEN', 'Bạn không có quyền đổi trạng thái công việc này');
      if (task.status !== status) {
        await db.execute(
          "UPDATE tasks SET status = ?, completed_at = IF(? = 'DONE', CURRENT_TIMESTAMP(3), NULL) WHERE id = ?",
          [status, status, taskId],
        );
        changed('task_updated', taskId, unchangedAssignee ? null : { assigneeId: task.assigneeId, title: task.title });
      }
      return { status };
    });
  }

  async findTask(db, id, taskId) {
    const [[task]] = await db.execute(
      `SELECT creator_id AS creatorId, title, description, status, DATE_FORMAT(due_at, '%Y-%m-%d') AS dueDate
       FROM tasks WHERE id = ? AND space_id = ? AND channel_id IS NULL FOR UPDATE`,
      [taskId, id],
    );
    assert(task, 404, 'TASK_NOT_FOUND', 'Không tìm thấy công việc');
    return task;
  }

  async validateAssignee(db, group, assigneeId) {
    if (assigneeId === null) return;
    const [[member]] = await db.execute(
      'SELECT 1 FROM space_members WHERE space_id = ? AND user_id = ? AND left_at IS NULL',
      [group.id, assigneeId],
    );
    assert(member, 422, 'ASSIGNEE_NOT_IN_GROUP', 'Người được giao phải là thành viên nhóm');
  }

  async assignTask(db, taskId, userId, assigneeId) {
    if (assigneeId === null) return;
    await db.execute(
      `INSERT INTO task_assignees (task_id, user_id, assigned_by) VALUES (?, ?, ?)
       ON DUPLICATE KEY UPDATE assigned_by = assigned_by`, [taskId, assigneeId, userId],
    );
  }

  async findCreateRequest(db, spaceId, actorId, kind, requestId) {
    if (requestId == null) return null;
    const [[prior]] = await db.execute(
      `SELECT resource_id AS id FROM collaboration_create_requests
       WHERE space_id = ? AND actor_id = ? AND kind = ? AND request_id = ?`,
      [spaceId, actorId, kind, requestId],
    );
    return prior?.id ?? null;
  }

  async rememberCreateRequest(db, spaceId, actorId, kind, requestId, resourceId) {
    if (requestId == null) return;
    await db.execute(
      `INSERT INTO collaboration_create_requests (space_id, actor_id, kind, request_id, resource_id)
       VALUES (?, ?, ?, ?, ?)`, [spaceId, actorId, kind, requestId, resourceId],
    );
  }

  requirePollChannel(group) {
    assert(group.channelAvailable, 409, 'CHANNEL_ARCHIVED', 'Kênh bình chọn đã lưu trữ hoặc không khả dụng');
  }
}
