import bcrypt from 'bcryptjs';

export async function seedDemo(repository) {
  const passwordHash = await bcrypt.hash('123456', 12);

  async function ensureUser(input) {
    const existing = await repository.findUserByAccount(input.email);
    return existing ?? repository.createUser({ ...input, passwordHash, phoneE164: null });
  }

  const minh = await ensureUser({
    username: 'minh.nguyen', email: 'minh.nguyen@gmail.com', displayName: 'Minh Nguyễn',
  });
  const tran = await ensureUser({
    username: 'bao.tran', email: 'bao.tran@gmail.com', displayName: 'Bảo Trân',
  });
  const linh = await ensureUser({
    username: 'ha.linh', email: 'ha.linh@gmail.com', displayName: 'Hà Linh',
  });

  if (!(await repository.areFriends(minh.id, tran.id))) {
    const request = await repository.createFriendRequest({
      requesterId: minh.id, addresseeId: tran.id, source: 'USERNAME', message: 'Kết bạn nhé!',
    });
    await repository.acceptFriendRequest(request.id, tran.id);
  }
  if (!(await repository.areFriends(linh.id, minh.id))
      && !(await repository.hasPendingFriendRequest(linh.id, minh.id))) {
    await repository.createFriendRequest({
      requesterId: linh.id, addresseeId: minh.id, source: 'QR', message: 'Chào Minh!',
    });
  }
}
