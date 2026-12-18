import { describe, expect, it } from 'vitest';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';

describe('demo seed', () => {
  it.each([false, true])('reuses a pending Bảo Trân request (reverse=%s)', async reverse => {
    const repository = new MemoryRepository();
    await seedDemo(repository);
    const minh = await repository.findUserByAccount('minh.nguyen@gmail.com');
    const tran = await repository.findUserByAccount('bao.tran@gmail.com');
    await repository.removeFriend(minh.id, tran.id);
    const pending = await repository.createFriendRequest({ requesterId: reverse ? tran.id : minh.id,
      addresseeId: reverse ? minh.id : tran.id, source: 'USERNAME', message: null });
    const count = repository.friendRequests.size;
    await seedDemo(repository);
    expect(repository.friendRequests.size).toBe(count);
    expect(repository.friendRequests.get(pending.id).status).toBe('ACCEPTED');
    expect(await repository.areFriends(minh.id, tran.id)).toBe(true);
  });
  it('does not recreate a pending request after Hà Linh becomes a friend', async () => {
    const repository = new MemoryRepository();
    const existingMinh = await repository.createUser({
      username: 'minh.nguyen',
      email: 'minh.nguyen@gmail.com',
      phoneE164: null,
      passwordHash: 'existing-password-hash',
      displayName: 'Minh Nguyễn',
    });
    await seedDemo(repository);

    const minh = await repository.findUserByAccount('minh.nguyen@gmail.com');
    const minhByPhone = await repository.findUserByAccount('+84912345678');
    const linh = await repository.findUserByAccount('ha.linh@gmail.com');
    const [request] = await repository.listIncomingFriendRequests(minh.id);

    expect(minh.id).toBe(existingMinh.id);
    expect(minhByPhone.id).toBe(existingMinh.id);
    expect(minh.phoneVerifiedAt).not.toBeNull();
    expect(minh.passwordHash).toBe('existing-password-hash');
    expect(request.requester.id).toBe(linh.id);
    await repository.acceptFriendRequest(request.id, minh.id);

    await seedDemo(repository);

    expect(await repository.areFriends(minh.id, linh.id)).toBe(true);
    expect(await repository.listIncomingFriendRequests(minh.id)).toHaveLength(0);
    expect(repository.users).toHaveLength(3);
  });
});
