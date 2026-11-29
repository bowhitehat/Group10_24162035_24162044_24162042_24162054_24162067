import { rateLimit } from 'express-rate-limit';
import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';

const id = z.coerce.number().int().positive().max(Number.MAX_SAFE_INTEGER);
const spaceInput = z.object({
  name: z.string().trim().min(1).max(120),
  description: z.string().trim().max(500).default(''),
});
const channelInput = z.object({
  name: z.string().trim().min(1).max(100),
  description: z.string().trim().max(300).default(''),
});
const roleColor = z.string().regex(/^#[0-9a-fA-F]{6}$/).transform((value) => value.toUpperCase()).nullable();
const roleInput = z.object({
  name: z.string().trim().min(1).max(60),
  colorHex: roleColor.default(null),
  permissions: z.object({
    manageChannels: z.boolean().default(false),
    manageMembers: z.boolean().default(false),
    manageRoles: z.boolean().default(false),
  }).strict(),
}).strict();

const roleUpdateInput = z.object({
  name: roleInput.shape.name.optional(),
  colorHex: roleColor.optional(),
  permissions: z.object({
    manageChannels: z.boolean().optional(),
    manageMembers: z.boolean().optional(),
    manageRoles: z.boolean().optional(),
  }).strict().optional(),
}).strict().refine((input) => Object.keys(input).length > 0, 'Cần ít nhất một trường thay đổi');

export function createSpaceRouter({ spaceService, requireAuth }) {
  const router = Router();
  router.use(requireAuth);

  const actor = (request) => request.auth.userId;
  const spaceId = (request) => id.parse(request.params.spaceId);
  const respond = (action, status = 200) => async (request, response) => {
    const data = await action(request);
    response.status(status).json({ success: true, data });
  };

  const templateKey = (request) => z.string().regex(/^(classroom|club|project|saved-[1-9][0-9]{0,15})$/)
    .parse(request.params.templateKey);
  router.get('/templates', respond((request) => spaceService.templates.list(actor(request))));
  router.get('/templates/:templateKey', respond((request) => spaceService.templates.preview(actor(request), templateKey(request))));
  router.post('/templates/:templateKey/create', validateBody(spaceInput.strict()),
    respond((request) => spaceService.templates.create(actor(request), templateKey(request), request.body), 201));
  router.delete('/templates/:templateKey',
    respond((request) => spaceService.templates.remove(actor(request), templateKey(request))));
  router.post('/:spaceId/templates', validateBody(spaceInput.strict()),
    respond((request) => spaceService.templates.save(spaceId(request), actor(request), request.body), 201));

  router.get('/join-requests/mine', respond((request) => spaceService.joinRequests.mine(
    actor(request), request.query.before == null ? undefined : id.parse(request.query.before))));
  router.post('/join-requests/:requestId/withdraw', validateBody(z.object({}).strict()),
    respond((request) => spaceService.joinRequests.withdraw(actor(request), id.parse(request.params.requestId))));
  router.get('/:spaceId/join-policy', respond((request) => spaceService.joinRequests.settings(spaceId(request), actor(request))));
  router.patch('/:spaceId/join-policy', validateBody(z.object({
    enabled: z.boolean(),
    questions: z.array(z.object({
      prompt: z.string().trim().min(1).max(200).transform((value) => value.normalize('NFC')),
      required: z.boolean().default(true),
    }).strict()).max(5),
  }).strict()), respond((request) => spaceService.joinRequests.settings(spaceId(request), actor(request), request.body)));
  router.get('/:spaceId/join-requests', respond((request) => spaceService.joinRequests.list(
    spaceId(request), actor(request), z.object({
      before: id.optional(),
      status: z.enum(['ALL', 'PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'EXPIRED', 'SUPERSEDED']).default('PENDING'),
    }).strict().parse(request.query))));
  router.post('/:spaceId/join-requests/:requestId/review', validateBody(z.object({
    action: z.enum(['APPROVE', 'REJECT']), note: z.string().trim().max(500).default(''),
  }).strict()), respond((request) => spaceService.joinRequests.review(
    spaceId(request), actor(request), id.parse(request.params.requestId), request.body)));

  router.get('/member-invitations', respond((request) => spaceService.listIncomingMemberInvitations(
    actor(request), request.query.before == null ? undefined : id.parse(request.query.before),
  )));
  router.post('/member-invitations/:invitationId/respond', validateBody(z.object({
    action: z.enum(['ACCEPT', 'DECLINE']),
  }).strict()), respond((request) => spaceService.respondMemberInvitation(
    actor(request), id.parse(request.params.invitationId), request.body.action,
  )));
  router.get('/:spaceId/invite-friends', respond((request) => spaceService.inviteFriends(spaceId(request), actor(request))));
  router.get('/:spaceId/member-invitations', respond((request) => spaceService.listSentMemberInvitations(
    spaceId(request), actor(request), request.query.before == null ? undefined : id.parse(request.query.before),
  )));
  router.post('/:spaceId/member-invitations/batch', validateBody(z.object({
    recipientIds: z.array(z.number().int().positive().max(Number.MAX_SAFE_INTEGER)).min(1).max(50)
      .refine((ids) => new Set(ids).size === ids.length, 'Danh sách người nhận không được trùng'),
  }).strict()), respond((request) => spaceService.sendMemberInvitations(
    spaceId(request), actor(request), request.body.recipientIds,
  )));
  router.post('/:spaceId/member-invitations', validateBody(z.object({
    recipientId: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  }).strict()), respond((request) => spaceService.sendMemberInvitation(
    spaceId(request), actor(request), request.body.recipientId,
  ), 201));
  router.delete('/:spaceId/member-invitations/:invitationId', respond((request) => spaceService.revokeMemberInvitation(
    spaceId(request), actor(request), id.parse(request.params.invitationId),
  )));

  const inviteToken = z.object({ token: z.string().regex(/^[A-Za-z0-9_-]{43}$/) }).strict();
  const inviteLimiter = rateLimit({
    windowMs: 60_000, limit: 30, keyGenerator: (request) => String(request.auth.userId),
    standardHeaders: true, legacyHeaders: false,
    message: { success: false, error: { code: 'INVITE_RATE_LIMIT', message: 'Bạn thao tác quá nhanh, vui lòng thử lại sau' } },
  });
  router.post('/invites/apply', inviteLimiter, validateBody(z.object({
    token: inviteToken.shape.token, policyVersion: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
    answers: z.array(z.object({ questionId: z.uuid(), answer: z.string().trim().max(1000) }).strict()).max(5),
  }).strict()), respond((request) => spaceService.joinRequests.submit(actor(request), request.body.token, request.body), 201));
  router.post('/invites/preview', inviteLimiter, validateBody(inviteToken),
    respond((request) => spaceService.useInvite(actor(request), request.body.token)));
  router.post('/invites/accept', inviteLimiter, validateBody(inviteToken),
    respond((request) => spaceService.useInvite(actor(request), request.body.token, true)));
  router.get('/:spaceId/invites', respond((request) => spaceService.listInvites(
    spaceId(request), actor(request), request.query.before == null ? undefined : id.parse(request.query.before),
  )));
  router.post('/:spaceId/invites', validateBody(z.object({
    expiresInHours: z.number().int().min(1).max(720).default(24),
    maxUses: z.number().int().min(1).max(1000).default(10),
  }).strict()), respond((request) => spaceService.createInvite(spaceId(request), actor(request), request.body), 201));
  router.delete('/:spaceId/invites/:inviteId', respond((request) => spaceService.revokeInvite(
    spaceId(request), actor(request), id.parse(request.params.inviteId),
  )));

  router.get('/', respond((request) => spaceService.list(actor(request))));
  router.post('/', validateBody(spaceInput),
    respond((request) => spaceService.create(actor(request), request.body), 201));
  router.post('/:spaceId/icon', validateBody(z.object({
    dataUrl: z.string().max(450000),
  }).strict()), respond((request) => spaceService.setIcon(spaceId(request), actor(request), request.body.dataUrl), 201));
  router.delete('/:spaceId/icon', respond((request) => spaceService.setIcon(spaceId(request), actor(request), null)));

  router.get('/:spaceId/audit', respond((request) => spaceService.audit(
    spaceId(request), actor(request), z.object({
      before: id.optional(), limit: z.coerce.number().int().min(1).max(50).default(20),
    }).parse(request.query),
  )));
  router.get('/:spaceId', respond((request) => spaceService.detail(spaceId(request), actor(request))));
  router.patch('/:spaceId', validateBody(spaceInput),
    respond((request) => spaceService.update(spaceId(request), actor(request), request.body)));
  router.delete('/:spaceId', respond((request) => spaceService.archive(spaceId(request), actor(request))));

  router.post('/:spaceId/owner', validateBody(z.object({
    newOwnerId: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  }).strict()), respond((request) => spaceService.transferOwner(
    spaceId(request), actor(request), request.body.newOwnerId,
  )));
  const categoryId = z.number().int().positive().max(Number.MAX_SAFE_INTEGER).nullable();
  const categoryInput = z.object({ name: z.string().trim().min(1).max(100).transform((value) => value.normalize('NFC')) }).strict();
  router.get('/:spaceId/categories', respond((request) => spaceService.categories.list(spaceId(request), actor(request))));
  router.post('/:spaceId/categories', validateBody(categoryInput),
    respond((request) => spaceService.categories.create(spaceId(request), actor(request), request.body), 201));
  router.patch('/:spaceId/categories/order', validateBody(z.object({
    categoryIds: z.array(z.number().int().positive().max(Number.MAX_SAFE_INTEGER)).max(100),
  }).strict()), respond((request) => spaceService.categories.reorder(spaceId(request), actor(request), request.body.categoryIds)));
  router.patch('/:spaceId/categories/:categoryId', validateBody(categoryInput),
    respond((request) => spaceService.categories.rename(spaceId(request), actor(request), id.parse(request.params.categoryId), request.body)));
  router.delete('/:spaceId/categories/:categoryId',
    respond((request) => spaceService.categories.remove(spaceId(request), actor(request), id.parse(request.params.categoryId))));
  router.patch('/:spaceId/channels/order', validateBody(z.object({
    categoryId, channelIds: z.array(z.number().int().positive().max(Number.MAX_SAFE_INTEGER)).max(5000),
  }).strict()), respond((request) => spaceService.categories.reorderChannels(spaceId(request), actor(request), request.body)));
  router.patch('/:spaceId/channels/:channelId/category', validateBody(z.object({ categoryId }).strict()),
    respond((request) => spaceService.categories.moveChannel(spaceId(request), actor(request), id.parse(request.params.channelId), request.body.categoryId)));

  const channelAccessInput = z.object({
    isPrivate: z.boolean(),
    defaultAccess: z.enum(['READ', 'WRITE']),
    rules: z.array(z.object({
      subjectType: z.enum(['ROLE', 'USER']),
      subjectId: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
      access: z.enum(['NONE', 'READ', 'WRITE']),
    }).strict()).max(500),
  }).strict();
  router.get('/:spaceId/channels/:channelId/access', respond((request) => spaceService.channelPermissions(
    spaceId(request), actor(request), id.parse(request.params.channelId),
  )));
  router.patch('/:spaceId/channels/:channelId/access', validateBody(channelAccessInput),
    respond((request) => spaceService.channelPermissions(
      spaceId(request), actor(request), id.parse(request.params.channelId), request.body,
    )));
  router.post('/:spaceId/channels', validateBody(channelInput.extend({
    isPrivate: z.boolean().optional(), defaultAccess: z.enum(['READ', 'WRITE']).optional(),
    rules: channelAccessInput.shape.rules.optional(), categoryId: categoryId.optional(),
  }).strict()),
    respond((request) => spaceService.createChannel(spaceId(request), actor(request), request.body), 201));
  router.patch('/:spaceId/channels/:channelId', validateBody(channelInput),
    respond((request) => spaceService.updateChannel(
      spaceId(request), actor(request), id.parse(request.params.channelId), request.body,
    )));
  router.delete('/:spaceId/channels/:channelId',
    respond((request) => spaceService.archiveChannel(
      spaceId(request), actor(request), id.parse(request.params.channelId),
    )));
  router.post('/:spaceId/channels/:channelId/restore',
    respond((request) => spaceService.restoreChannel(
      spaceId(request), actor(request), id.parse(request.params.channelId),
    )));
  router.post('/:spaceId/roles', validateBody(roleInput),
    respond((request) => spaceService.createRole(spaceId(request), actor(request), request.body), 201));
  router.patch('/:spaceId/roles/order', validateBody(z.object({
    roleIds: z.array(z.number().int().positive().max(Number.MAX_SAFE_INTEGER)).max(49),
  }).strict()), respond((request) => spaceService.reorderRoles(spaceId(request), actor(request), request.body.roleIds)));
  router.patch('/:spaceId/roles/:roleId', validateBody(roleUpdateInput),
    respond((request) => spaceService.updateRole(
      spaceId(request), actor(request), id.parse(request.params.roleId), request.body,
    )));
  router.delete('/:spaceId/roles/:roleId', validateBody(z.object({
    replacementRoleId: z.number().int().positive().max(Number.MAX_SAFE_INTEGER).optional(),
  }).default({})), respond((request) => spaceService.deleteRole(
    spaceId(request), actor(request), id.parse(request.params.roleId), request.body.replacementRoleId,
  )));
  router.post('/:spaceId/members', validateBody(z.object({
    username: z.string().trim().toLowerCase().min(3).max(40).regex(/^[a-z0-9_.]+$/),
  })), respond((request) => spaceService.addMember(spaceId(request), actor(request), request.body.username), 201));
  router.patch('/:spaceId/members/:memberId', validateBody(z.object({ roleId: z.number().int().positive() })),
    respond((request) => spaceService.changeRole(
      spaceId(request), actor(request), id.parse(request.params.memberId), request.body.roleId,
    )));
  router.delete('/:spaceId/members/me',
    respond((request) => spaceService.removeMember(spaceId(request), actor(request), actor(request))));
  router.delete('/:spaceId/members/:memberId',
    respond((request) => spaceService.removeMember(
      spaceId(request), actor(request), id.parse(request.params.memberId),
    )));

  return router;
}
