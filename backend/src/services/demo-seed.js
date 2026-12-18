import bcrypt from 'bcryptjs';

export async function seedDemo(repository) {
  const passwordHash = await bcrypt.hash('123456', 12);

  async function ensureUser(input) {
    const byEmail = await repository.findUserByAccount(input.email);
    const byPhone = await repository.findUserByAccount(input.phoneE164);
    if (byEmail && byPhone && Number(byEmail.id) !== Number(byPhone.id)) {
      throw new Error(`Seed conflict: ${input.email} and ${input.phoneE164} belong to different users`);
    }
    const existing = byEmail ?? byPhone;
    if (!existing) return repository.createUser({ ...input, passwordHash });
    // Chỉ bổ sung dữ liệu còn thiếu để chạy seed nhiều lần không ghi đè
    // số điện thoại mà người dùng đã tự đổi sau đó.
    if (!existing.phoneE164) {
      return repository.updateUser(existing.id, {
        phoneE164: input.phoneE164,
        phoneVerifiedAt: new Date(),
      });
    }
    return existing;
  }

  const minh = await ensureUser({
    username: 'minh.nguyen', email: 'minh.nguyen@gmail.com',
    phoneE164: '+84912345678', displayName: 'Minh Nguyễn',
  });
  const tran = await ensureUser({
    username: 'bao.tran', email: 'bao.tran@gmail.com',
    phoneE164: '+84987654321', displayName: 'Bảo Trân',
  });
  const linh = await ensureUser({
    username: 'ha.linh', email: 'ha.linh@gmail.com',
    phoneE164: '+84911222333', displayName: 'Hà Linh',
  });

  if (!(await repository.areFriends(minh.id, tran.id))) {
    const outgoing = await repository.listOutgoingFriendRequests(minh.id);
    const incoming = await repository.listIncomingFriendRequests(minh.id);
    const existing = outgoing.find(request => Number(request.addresseeId) === Number(tran.id))
      ?? incoming.find(request => Number(request.requesterId) === Number(tran.id));
    const request = existing ?? await repository.createFriendRequest({
      requesterId: minh.id, addresseeId: tran.id, source: 'USERNAME', message: 'Kết bạn nhé!',
    });
    await repository.acceptFriendRequest(request.id, request.addresseeId);
  }
  if (!(await repository.areFriends(linh.id, minh.id))
      && !(await repository.hasPendingFriendRequest(linh.id, minh.id))) {
    await repository.createFriendRequest({
      requesterId: linh.id, addresseeId: minh.id, source: 'QR', message: 'Chào Minh!',
    });
  }
}
