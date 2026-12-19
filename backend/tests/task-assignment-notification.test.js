import { it, expect, vi } from 'vitest';
import { CollaborationRepository } from '../src/repositories/collaboration-repository.js';
import { migrateTaskNotificationSchema } from '../src/services/task-notification-migration.js';
vi.mock('../src/services/channel-access.js', () => ({ conversationAccess: async () => ({ canSend: true }) }));
function fixture() {
  const events = [], notify = vi.fn(async () => events.push('notify'));
  const db = { execute: vi.fn(async sql => {
    if (sql.includes('SELECT user_id AS id')) return [[{ id: 2 }]];
    if (sql.includes('CASE WHEN')) return [[{ id: 5, enabled: true, channelSpaceId: 5, channelAvailable: true, role: 'OWNER' }]];
    return sql.includes('INSERT INTO tasks') ? [{ insertId: 12 }] : [[]];
  }) };
  const repo = new CollaborationRepository({}, { notificationService: { notify } });
  repo.transaction = async action => { const value = await action(db); events.push('commit'); return value; };
  repo.validateAssignee = vi.fn(); repo.assignTask = vi.fn(); repo.rememberCreateRequest = vi.fn();
  repo.findCreateRequest = vi.fn(async () => null);
  repo.findTask = vi.fn(async () => ({ creatorId: 1, title: 'Before', description: null, dueDate: null }));
  return { repo, notify, events };
}
const task = { title: 'Work', description: null, dueDate: null, assigneeId: 2 };
it('sends the assignment destination after commit', async () => {
  const f = fixture(); await f.repo.createTask(5, 1, task);
  expect(f.events).toEqual(['commit', 'notify']);
  expect(f.notify).toHaveBeenCalledWith(2, expect.objectContaining({ type: 'TASK_ASSIGNED', data: { spaceId: '5', taskId: '12' } }));
});
it('notifies a reassignment but not an ordinary edit', async () => {
  const f = fixture(); await f.repo.editTask(5, 1, 12, task); expect(f.notify).not.toHaveBeenCalled();
  await f.repo.editTask(5, 1, 12, { ...task, assigneeId: 3 });
  expect(f.notify).toHaveBeenCalledOnce(); expect(f.notify.mock.calls[0][0]).toBe(3);
});
it('does not notify unassigned, self-assigned or duplicate creations', async () => {
  const f = fixture(); await f.repo.createTask(5, 1, { ...task, assigneeId: null });
  await f.repo.createTask(5, 1, { ...task, assigneeId: 1 });
  f.repo.findCreateRequest.mockResolvedValue(12); await f.repo.createTask(5, 1, task);
  expect(f.notify).not.toHaveBeenCalled();
});
it('does not notify a rollback and preserves a successful write if push fails', async () => {
  const f = fixture(); f.repo.assignTask.mockRejectedValueOnce(new Error('rollback'));
  await expect(f.repo.createTask(5, 1, task)).rejects.toThrow('rollback'); expect(f.notify).not.toHaveBeenCalled();
  f.notify.mockRejectedValueOnce(new Error('offline'));
  await expect(f.repo.createTask(5, 1, task)).resolves.toEqual({ id: 12 });
});
it('preserves existing ENUM types and skips migration when already installed', async () => {
  const db = { query: vi.fn().mockResolvedValueOnce([[{ columnType: "enum('SECURITY','BIRTHDAY')" }]]).mockResolvedValueOnce([]) };
  await migrateTaskNotificationSchema(db);
  expect(db.query.mock.calls[1][0]).toContain("enum('SECURITY','BIRTHDAY','TASK_ASSIGNED')");
  const next = { query: vi.fn(async () => [[{ columnType: "enum('SECURITY','TASK_ASSIGNED')" }]]) };
  await migrateTaskNotificationSchema(next); expect(next.query).toHaveBeenCalledOnce();
});
