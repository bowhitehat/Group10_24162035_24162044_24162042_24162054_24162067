import request from 'supertest';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';

const group = '/api/v1/collaboration/groups/42';
const task = { title: 'Chuẩn bị demo', description: null, assigneeId: null, dueDate: null };
let api;
let token;
let collaboration;
let userId;

beforeEach(async () => {
  const container = createContainer(testConfig());
  const user = await container.repository.createUser({ username: 'validation.actor',
    email: 'validation@example.invalid', passwordHash: 'fixture-only', displayName: 'Validation Actor' });
  userId = user.id;
  const session = await container.repository.createSession({
    userId, deviceId: 1, expiresAt: new Date(Date.now() + 60_000).toISOString(),
  });
  token = container.authService.signAccessToken(userId, session.id);
  collaboration = {
    createPoll: vi.fn().mockResolvedValue({ id: 10 }),
    vote: vi.fn().mockResolvedValue({ optionId: 3 }),
    createTask: vi.fn().mockResolvedValue({ id: 11 }),
    editTask: vi.fn().mockResolvedValue({ id: 11 }),
    setTaskStatus: vi.fn().mockResolvedValue({ status: 'DONE' }),
    notifyChange: vi.fn().mockResolvedValue(undefined),
  };
  api = request(createApp({ ...container, collaboration }));
});

function send(method, url, body) {
  return api[method](url).set('Authorization', 'Bearer ' + token).send(body);
}

describe('TV4 Poll/Task API validation', () => {
  it('requires a TV1 session before creating a poll or task', async () => {
    await api.post(group + '/polls').send({}).expect(401);
    await api.post(group + '/tasks').send(task).expect(401);
    expect(collaboration.createPoll).not.toHaveBeenCalled();
    expect(collaboration.createTask).not.toHaveBeenCalled();
  });

  it.each([
    ['câu hỏi trống', { question: '  ', options: ['A', 'B'] }, ['question']],
    ['câu hỏi quá dài', { question: 'x'.repeat(501), options: ['A', 'B'] }, ['question']],
    ['chỉ có một lựa chọn', { question: 'Chọn?', options: ['A'] }, ['options']],
    ['quá mười lựa chọn', { question: 'Chọn?', options: Array.from({ length: 11 }, (_, i) => String(i)) }, ['options']],
    ['lựa chọn trống', { question: 'Chọn?', options: ['A', '  '] }, ['options', 1]],
    ['lựa chọn quá dài', { question: 'Chọn?', options: ['A', 'x'.repeat(301)] }, ['options', 1]],
    ['lựa chọn trùng', { question: 'Chọn?', options: ['  Thứ Hai', 'thứ hai  '] }, ['options']],
  ])('rejects a poll with %s', async (_label, body, path) => {
    const { body: response } = await send('post', group + '/polls', body).expect(422);
    expect(response.error).toMatchObject({
      code: 'VALIDATION_ERROR',
      details: expect.arrayContaining([expect.objectContaining({ path })]),
    });
    expect(collaboration.createPoll).not.toHaveBeenCalled();
  });

  it('normalizes a valid poll before creating it', async () => {
    await send('post', group + '/polls', { question: '  Họp lúc nào?  ', options: ['  7h ', ' 8h'] }).expect(201);
    expect(collaboration.createPoll).toHaveBeenCalledWith(42, userId, {
      question: 'Họp lúc nào?', options: ['7h', '8h'],
    });
    expect(collaboration.notifyChange).not.toHaveBeenCalled();
  });

  it.each(['0', '0xA', '1e1', '10.0', '9007199254740992'])('rejects invalid path ID %s', async (pollId) => {
    await send('put', group + '/polls/' + pollId + '/vote', { optionId: 3 }).expect(422);
    expect(collaboration.vote).not.toHaveBeenCalled();
  });

  it.each([0, -1, 1.5, '3'])('rejects invalid option ID %s', async (optionId) => {
    await send('put', group + '/polls/10/vote', { optionId }).expect(422);
    expect(collaboration.vote).not.toHaveBeenCalled();
  });

  it.each([
    ['title', '  '], ['title', 'x'.repeat(201)], ['description', 'x'.repeat(4001)],
    ['assigneeId', -1], ['assigneeId', '2'], ['dueDate', '2026-02-30'], ['dueDate', '11/11/2026'],
  ])('rejects invalid task field %s on create and edit', async (field, value) => {
    const body = { ...task, [field]: value };
    for (const [method, path] of [['post', '/tasks'], ['put', '/tasks/11']]) {
      const { body: response } = await send(method, group + path, body).expect(422);
      expect(response.error.details[0].path).toEqual([field]);
    }
    expect(collaboration.createTask).not.toHaveBeenCalled();
    expect(collaboration.editTask).not.toHaveBeenCalled();
  });

  it('normalizes the task title and treats a blank description as null', async () => {
    await send('post', group + '/tasks', { ...task, title: '  Chuẩn bị demo  ', description: '  ' }).expect(201);
    expect(collaboration.createTask).toHaveBeenCalledWith(42, userId, task);
    expect(collaboration.notifyChange).not.toHaveBeenCalled();
  });

  it('rejects an unknown task status', async () => {
    const { body } = await send('patch', group + '/tasks/11/status', { status: 'ARCHIVED' }).expect(422);
    expect(body.error.details[0].message).toBe('Trạng thái công việc không hợp lệ');
    expect(collaboration.setTaskStatus).not.toHaveBeenCalled();
  });

  it('returns 400 for invalid JSON and 413 for a body over the server limit', async () => {
    const header = 'Bearer ' + token;
    const malformed = await api.post(group + '/polls').set('Authorization', header)
      .type('json').send('{"question":').expect(400);
    expect(malformed.body.error.code).toBe('INVALID_JSON');
    const oversized = await send('post', group + '/tasks', { ...task, description: 'x'.repeat(513 * 1024) }).expect(413);
    expect(oversized.body.error.code).toBe('PAYLOAD_TOO_LARGE');
  });
});
