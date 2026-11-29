import { randomUUID } from 'node:crypto';
import { assert } from '../utils/api-error.js';
import { publicJoinRequest } from './space-join-state.js';

function requireReviewer(access) {
  assert(access.isOwner || access.role?.permissions.manageMembers,
    403, 'SPACE_FORBIDDEN', 'Bạn cần quyền quản lý thành viên để duyệt yêu cầu');
}

export class SpaceJoinService {
  constructor(spaces) { this.spaces = spaces; }

  settings(spaceId, userId, input) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireReviewer(access);
      const before = await tx.getJoinPolicy(spaceId);
      if (!input) return before;
      this.spaces.requireOwner(access);
      assert(!input.enabled || input.questions.length > 0, 422, 'JOIN_QUESTIONS_REQUIRED', 'Cần ít nhất một câu hỏi khi bật duyệt');
      const names = input.questions.map((q) => q.prompt.normalize('NFC').toLowerCase());
      assert(new Set(names).size === names.length, 422, 'JOIN_QUESTION_DUPLICATE', 'Câu hỏi không được trùng nhau');
      const oldQuestions = before.questions.map(({ prompt, required }) => ({ prompt, required }));
      if (before.enabled === input.enabled && JSON.stringify(oldQuestions) === JSON.stringify(input.questions)) return before;
      const after = { enabled: input.enabled, version: before.version + 1,
        questions: input.questions.map((q) => ({ id: randomUUID(), ...q })) };
      await tx.setJoinPolicy(spaceId, after);
      await tx.appendAudit(spaceId, userId, 'JOIN_POLICY_UPDATED', spaceId, 'Cập nhật điều kiện tham gia UniSpace',
        { before, after });
      return after;
    });
  }

  async mine(userId, before) {
    const page = await this.spaces.spaces.listJoinRequests({ applicantId: userId, before });
    return { ...page, items: page.items.map(publicJoinRequest) };
  }

  list(spaceId, userId, { status = 'PENDING', before } = {}) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireReviewer(access);
      const page = await tx.listJoinRequests({ spaceId, status, before });
      return { ...page, items: page.items.map(publicJoinRequest) };
    });
  }

  submit(userId, token, input) {
    return this.spaces.withInvite(userId, token, async (tx, space, invite, _user, _members, existing) => {
      assert(!existing, 409, 'ALREADY_SPACE_MEMBER', 'Bạn đã là thành viên UniSpace');
      const policy = await tx.getJoinPolicy(space.id);
      assert(policy.enabled, 409, 'JOIN_APPROVAL_DISABLED', 'Nhóm đã tắt duyệt. Hãy xem lại lời mời để tham gia');
      const pending = await tx.findLatestJoinRequest(space.id, userId, true);
      if (pending?.status === 'PENDING') {
        const supplied = new Map(input.answers.map((answer) => [answer.questionId, answer.answer]));
        assert(pending.policyVersion === input.policyVersion && supplied.size === input.answers.length
          && [...supplied.keys()].every((id) => pending.answers.some((answer) => answer.questionId === id))
          && pending.answers.every((answer) => answer.answer === (supplied.get(answer.questionId) ?? '')),
        409, 'JOIN_REQUEST_PENDING', 'Bạn đã có đơn chờ duyệt. Hãy rút đơn trước khi gửi câu trả lời mới');
        return publicJoinRequest(pending);
      }
      if (pending) await tx.resolveJoinRequest(pending.id, 'EXPIRED');
      assert(policy.version === input.policyVersion, 409, 'JOIN_POLICY_CHANGED', 'Câu hỏi đã thay đổi. Hãy tải lại câu hỏi trước khi gửi');
      const supplied = new Map(input.answers.map((answer) => [answer.questionId, answer.answer]));
      assert(supplied.size === input.answers.length && [...supplied.keys()].every((id) => policy.questions.some((q) => q.id === id)),
        422, 'JOIN_ANSWERS_INVALID', 'Câu trả lời bị trùng hoặc không thuộc biểu mẫu hiện tại');
      const answers = policy.questions.map((q) => ({ questionId: q.id, prompt: q.prompt,
        required: q.required, answer: supplied.get(q.id) ?? '' }));
      assert(answers.every((answer) => !answer.required || answer.answer.length > 0),
        422, 'JOIN_ANSWERS_REQUIRED', 'Vui lòng trả lời đầy đủ các câu hỏi bắt buộc');
      assert(await tx.pendingJoinRequestCount(space.id) < 500, 409, 'JOIN_QUEUE_FULL', 'Nhóm đang có quá nhiều đơn chờ xử lý. Hãy thử lại sau');
      const request = await tx.createJoinRequest(space.id, userId, { inviteId: invite.id,
        policyVersion: policy.version, answers,
        expiresAt: new Date(Math.min(Date.parse(invite.expiresAt), Date.now() + 7 * 24 * 3600000)).toISOString() });
      await tx.appendAudit(space.id, userId, 'JOIN_REQUEST_SUBMITTED', request.id, 'Gửi yêu cầu tham gia UniSpace',
        { applicantId: userId, requestId: request.id });
      return publicJoinRequest(request);
    });
  }

  async withdraw(userId, requestId) {
    const found = await this.spaces.spaces.findJoinRequest(requestId);
    assert(found?.applicantId === userId, 404, 'JOIN_REQUEST_NOT_FOUND', 'Không tìm thấy đơn của bạn');
    return this.spaces.spaces.transaction(async (tx) => {
      const space = await tx.findSpaceForUpdate(found.spaceId);
      assert(space, 404, 'JOIN_REQUEST_NOT_FOUND', 'UniSpace không còn khả dụng');
      const request = await tx.findJoinRequest(requestId, true);
      assert(request?.applicantId === userId, 404, 'JOIN_REQUEST_NOT_FOUND', 'Không tìm thấy đơn của bạn');
      if (request.status === 'WITHDRAWN') return publicJoinRequest(request);
      assert(request.status !== 'EXPIRED', 410, 'JOIN_REQUEST_EXPIRED', 'Đơn hoặc lời mời đã hết hiệu lực');
      assert(request.status === 'PENDING', 409, 'JOIN_REQUEST_RESOLVED', 'Đơn đã được xử lý');
      await tx.resolveJoinRequest(requestId, 'WITHDRAWN');
      await tx.appendAudit(space.id, userId, 'JOIN_REQUEST_WITHDRAWN', requestId, 'Rút yêu cầu tham gia UniSpace',
        { applicantId: userId, requestId });
      return publicJoinRequest(await tx.findJoinRequest(requestId));
    });
  }

  review(spaceId, userId, requestId, { action, note }) {
    return this.spaces.inSpace(spaceId, userId, async (tx, space, access, members) => {
      requireReviewer(access);
      const request = await tx.findJoinRequest(requestId, true, spaceId);
      assert(request?.spaceId === spaceId, 404, 'JOIN_REQUEST_NOT_FOUND', 'Không tìm thấy đơn trong UniSpace này');
      const desired = action === 'APPROVE' ? 'APPROVED' : 'REJECTED';
      // A retry must not recreate membership after removal or consume an invite twice.
      if (request.status === desired) return publicJoinRequest(request);
      assert(request.status !== 'EXPIRED', 410, 'JOIN_REQUEST_EXPIRED', 'Đơn hoặc lời mời đã hết hiệu lực');
      assert(request.status === 'PENDING', 409, 'JOIN_REQUEST_RESOLVED', 'Đơn đã được xử lý');
      if (action === 'APPROVE') {
        assert(await tx.findJoiningUser(request.applicantId), 403, 'INVITE_USER_INACTIVE', 'Tài khoản xin tham gia không còn hoạt động');
        const invite = await tx.findInviteById(spaceId, request.inviteId);
        assert(invite && !invite.revokedAt && Date.parse(invite.expiresAt) > Date.now()
          && invite.uses < invite.maxUses, 410, 'JOIN_REQUEST_EXPIRED', 'Lời mời đã hết hiệu lực hoặc hết lượt');
        const existing = members.some((member) => member.userId === request.applicantId);
        if (!existing) {
          const role = (await tx.listRoles(spaceId)).find((r) => r.isDefault && r.name === 'Member');
          assert(role, 409, 'SPACE_ROLES_REQUIRED', 'UniSpace chưa có vai trò Member');
          await tx.setMember(spaceId, request.applicantId, role.id);
          await tx.resolveJoinRequest(requestId, desired, userId, note);
          await this.spaces.syncMembership(tx, space, { userId: request.applicantId, role });
          await tx.consumeInvite(invite.id);
        }
      }
      await tx.resolveJoinRequest(requestId, desired, userId, note);
      await tx.appendAudit(spaceId, userId, 'JOIN_REQUEST_' + desired, requestId,
        action === 'APPROVE' ? 'Chấp nhận yêu cầu tham gia UniSpace' : 'Từ chối yêu cầu tham gia UniSpace',
        { applicantId: request.applicantId, requestId, note });
      return publicJoinRequest(await tx.findJoinRequest(requestId));
    });
  }
}
