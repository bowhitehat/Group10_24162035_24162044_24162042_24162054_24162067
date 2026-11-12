import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';
import { assert } from '../utils/api-error.js';

const id = z.number().int().positive();
const pathId = z.coerce.number().int().positive();
const groupName = z.object({ name: z.string().trim().min(1).max(120) });
const pollInput = z.object({
  question: z.string().trim().min(1).max(500),
  options: z.array(z.string().trim().min(1).max(300)).min(2).max(10)
    .refine((options) => new Set(options.map((option) => option.toLowerCase())).size === options.length,
      'Các lựa chọn không được trùng nhau'),
});
const taskInput = z.object({
  title: z.string().trim().min(1).max(200),
  description: z.string().trim().max(4000).nullable(),
  assigneeId: id.nullable(),
  dueDate: z.iso.date().refine((date) => date >= '1000-01-01').nullable(),
});
const taskStatus = z.enum(['TODO', 'IN_PROGRESS', 'DONE', 'CANCELED']);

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
  route('post', '/:groupId/polls', pollInput, (user, p, body) =>
    collaboration.createPoll(p.groupId, user, body), 201);
  route('put', '/:groupId/polls/:pollId/vote', z.object({ optionId: id }), (user, p, body) =>
    collaboration.vote(p.groupId, user, p.pollId, body.optionId));
  route('post', '/:groupId/polls/:pollId/close', null, (user, p) =>
    collaboration.closePoll(p.groupId, user, p.pollId));
  route('post', '/:groupId/tasks', taskInput, (user, p, body) =>
    collaboration.createTask(p.groupId, user, body), 201);
  route('put', '/:groupId/tasks/:taskId', taskInput, (user, p, body) =>
    collaboration.editTask(p.groupId, user, p.taskId, body));
  route('patch', '/:groupId/tasks/:taskId/status', z.object({ status: taskStatus }), (user, p, body) =>
    collaboration.setTaskStatus(p.groupId, user, p.taskId, body.status));
  return router;
}
