import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';
import { assert } from '../utils/api-error.js';

const id = z.number({ error: 'ID phải là số nguyên dương' })
  .int({ error: 'ID phải là số nguyên an toàn' })
  .positive({ error: 'ID phải lớn hơn 0' });
const pathId = z.string().regex(/^\d+$/, 'ID trên đường dẫn phải gồm chữ số').transform(Number).pipe(id);
const groupName = z.object({ name: z.string().trim().min(1).max(120) });
const pollInput = z.object({
  question: z.string({ error: 'Cần nhập câu hỏi' }).trim()
    .min(1, 'Cần nhập câu hỏi').max(500, 'Câu hỏi tối đa 500 ký tự'),
  options: z.array(
    z.string({ error: 'Lựa chọn phải là văn bản' }).trim()
      .min(1, 'Lựa chọn không được để trống').max(300, 'Mỗi lựa chọn tối đa 300 ký tự'),
    { error: 'Cần nhập từ 2 đến 10 lựa chọn' },
  ).min(2, 'Cần nhập ít nhất 2 lựa chọn').max(10, 'Chỉ được nhập tối đa 10 lựa chọn')
    .refine((options) => new Set(options.map((option) => option.toLowerCase())).size === options.length,
      'Các lựa chọn không được trùng nhau'),
});
const taskInput = z.object({
  title: z.string({ error: 'Cần nhập tên công việc' }).trim()
    .min(1, 'Cần nhập tên công việc').max(200, 'Tên công việc tối đa 200 ký tự'),
  description: z.string({ error: 'Mô tả phải là văn bản hoặc null' }).trim()
    .max(4000, 'Mô tả tối đa 4000 ký tự').nullable().transform((value) => value || null),
  assigneeId: id.nullable(),
  dueDate: z.iso.date({ error: 'Hạn phải là ngày hợp lệ theo dạng YYYY-MM-DD' })
    .refine((date) => date >= '1000-01-01', 'Năm của hạn công việc phải từ 1000 trở đi').nullable(),
});
const taskStatus = z.enum(['TODO', 'IN_PROGRESS', 'DONE', 'CANCELED'],
  { error: 'Trạng thái công việc không hợp lệ' });
const messageTaskInput = taskInput.extend({
  messageId: id,
  requestId: z.uuid({ error: 'Mã yêu cầu phải là UUID' }).transform((value) => value.toLowerCase()),
});

export function createCollaborationRouter({ collaboration, requireAuth }) {
  const router = Router();
  router.use(requireAuth, (_request, _response, next) => {
    assert(collaboration, 503, 'COLLABORATION_REQUIRES_MYSQL', 'Cộng tác cần backend MySQL');
    next();
  });

  const route = (method, path, body, action, status = 200) => {
    const handler = async (request, response) => {
      const params = Object.fromEntries(
        Object.entries(request.params).map(([key, value]) => [key, pathId.parse(value)]),
      );
      const data = await action(request.auth.userId, params, request.body);
      response.status(status).json({ success: true, data });
    };
    router[method](path, ...(body ? [validateBody(body), handler] : [handler]));
  };
  const changed = async (result, type, spaceId, resourceId = result?.id) => {
    if (typeof collaboration.notifyChange === 'function') {
      await collaboration.notifyChange(type, spaceId, resourceId);
    }
    return result;
  };

  route('get', '/', null, (user) => collaboration.listGroups(user));
  route('get', '/capabilities', null, () => collaboration.capabilities());
  route('post', '/:groupId/enable', null, (user, p) => collaboration.enable(p.groupId, user));
  route('post', '/', groupName, (user, _, body) => collaboration.createGroup(user, body.name), 201);
  route('get', '/:groupId', null, (user, p) => collaboration.getGroup(p.groupId, user));
  route('patch', '/:groupId', groupName, (user, p, body) =>
    collaboration.renameGroup(p.groupId, user, body.name));
  route('post', '/:groupId/members', z.object({ userId: id }), (user, p, body) =>
    collaboration.addMember(p.groupId, user, body.userId), 201);
  route('delete', '/:groupId/members/:memberId', null, (user, p) =>
    collaboration.removeMember(p.groupId, user, p.memberId));
  route('post', '/:groupId/polls', pollInput, async (user, p, body) =>
    changed(await collaboration.createPoll(p.groupId, user, body),
      'poll_created', p.groupId), 201);
  route('put', '/:groupId/polls/:pollId/vote', z.object({ optionId: id }), async (user, p, body) =>
    changed(await collaboration.vote(p.groupId, user, p.pollId, body.optionId),
      'poll_updated', p.groupId, p.pollId));
  route('post', '/:groupId/polls/:pollId/close', null, async (user, p) =>
    changed(await collaboration.closePoll(p.groupId, user, p.pollId),
      'poll_closed', p.groupId, p.pollId));
  route('post', '/:groupId/tasks', taskInput, async (user, p, body) =>
    changed(await collaboration.createTask(p.groupId, user, body),
      'task_created', p.groupId), 201);
  route('get', '/:groupId/source-messages/:messageId', null, (user, p) =>
    collaboration.getSourceMessage(p.groupId, user, p.messageId));
  route('post', '/:groupId/tasks/from-message', messageTaskInput, async (user, p, body) =>
    changed(await collaboration.createTaskFromMessage(p.groupId, user, body),
      'task_created', p.groupId), 201);
  route('put', '/:groupId/tasks/:taskId', taskInput, async (user, p, body) =>
    changed(await collaboration.editTask(p.groupId, user, p.taskId, body),
      'task_updated', p.groupId, p.taskId));
  route('patch', '/:groupId/tasks/:taskId/status', z.object({ status: taskStatus }), async (user, p, body) =>
    changed(await collaboration.setTaskStatus(p.groupId, user, p.taskId, body.status),
      'task_updated', p.groupId, p.taskId));
  return router;
}
