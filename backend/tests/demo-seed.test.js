import { describe, expect, it } from 'vitest';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';

describe('demo seed', () => {
  it('does not recreate a pending request after Hà Linh becomes a friend', async () => {
    const repository = new MemoryRepository();
    await seedDemo(repository);

    const minh = await repository.findUserByAccount('minh.nguyen@gmail.com');
    const linh = await repository.findUserByAccount('ha.linh@gmail.com');
    const [request] = await repository.listIncomingFriendRequests(minh.id);

    expect(request.requester.id).toBe(linh.id);
    await repository.acceptFriendRequest(request.id, minh.id);

    await seedDemo(repository);

    expect(await repository.areFriends(minh.id, linh.id)).toBe(true);
    expect(await repository.listIncomingFriendRequests(minh.id)).toHaveLength(0);
  });
});
