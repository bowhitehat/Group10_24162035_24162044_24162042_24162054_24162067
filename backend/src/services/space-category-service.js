import { assert } from '../utils/api-error.js';

const categoryIdOf = (channel) => channel.categoryId ?? null;
const sameOrder = (before, after) => before.length === after.length && before.every((id, i) => id === after[i]);
const normalizedName = (name) => name.normalize('NFC').toLowerCase();

function requireManager(access) {
  assert(access.isOwner || access.role?.permissions?.manageChannels,
    403, 'SPACE_FORBIDDEN', 'Bạn cần quyền quản lý kênh để quản lý danh mục');
}

function requireCategory(categories, categoryId) {
  const category = categories.find((item) => item.id === categoryId);
  assert(category, 404, 'CATEGORY_NOT_FOUND', 'Không tìm thấy danh mục trong UniSpace này');
  return category;
}

export function nextChannelPosition(channels, categoryId) {
  return Math.max(-1, ...channels.filter((ch) => categoryIdOf(ch) === categoryId).map((ch) => ch.position ?? 0)) + 1;
}

export class SpaceCategoryService {
  constructor(spaces) {
    this.spaces = spaces;
  }

  async list(spaceId, userId) {
    return (await this.spaces.detail(spaceId, userId)).categories;
  }

  create(spaceId, userId, input) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireManager(access);
      const categories = await tx.listCategories(spaceId);
      assert(categories.length < 100, 409, 'CATEGORY_LIMIT', 'Mỗi UniSpace hỗ trợ tối đa 100 danh mục');
      assert(!categories.some((item) => normalizedName(item.name) === normalizedName(input.name)),
        409, 'CATEGORY_NAME_EXISTS', 'Tên danh mục đã tồn tại');
      const category = await tx.createCategory(spaceId, {
        name: input.name, position: Math.max(-1, ...categories.map((item) => item.position)) + 1,
      });
      await tx.appendAudit(spaceId, userId, 'CATEGORY_CREATED', category.id, 'Tạo danh mục ' + category.name,
        { before: null, after: category });
      return category;
    });
  }

  rename(spaceId, userId, categoryId, input) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireManager(access);
      const categories = await tx.listCategories(spaceId);
      const category = requireCategory(categories, categoryId);
      assert(!categories.some((item) => item.id !== categoryId && normalizedName(item.name) === normalizedName(input.name)),
        409, 'CATEGORY_NAME_EXISTS', 'Tên danh mục đã tồn tại');
      if (category.name !== input.name) {
        await tx.renameCategory(spaceId, categoryId, input.name);
        await tx.appendAudit(spaceId, userId, 'CATEGORY_UPDATED', categoryId, 'Đổi tên danh mục ' + category.name + ' → ' + input.name,
          { before: category, after: { ...category, name: input.name } });
      }
      return { ...category, name: input.name };
    });
  }

  remove(spaceId, userId, categoryId) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireManager(access);
      const category = requireCategory(await tx.listCategories(spaceId), categoryId);
      const channels = await tx.listChannels(spaceId, { includeArchived: true });
      const movedChannelIds = channels.filter((ch) => categoryIdOf(ch) === categoryId).map((ch) => ch.id);
      // Cascading only the assignments leaves channel, conversation, ACL and TV4 IDs untouched.
      await tx.deleteCategory(spaceId, categoryId);
      await tx.appendAudit(spaceId, userId, 'CATEGORY_DELETED', categoryId, 'Xóa danh mục ' + category.name,
        { before: category, after: null, movedChannelIds });
      return { deleted: true, movedChannelIds };
    });
  }

  reorder(spaceId, userId, categoryIds) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireManager(access);
      const categories = await tx.listCategories(spaceId);
      const before = categories.map((item) => item.id);
      assert(categoryIds.length === before.length && new Set(categoryIds).size === categoryIds.length
        && categoryIds.every((id) => before.includes(id)), 409, 'CATEGORY_ORDER_STALE',
      'Danh sách danh mục đã thay đổi. Tải lại trước khi sắp xếp.');
      if (!sameOrder(before, categoryIds)) {
        for (const [position, id] of categoryIds.entries()) await tx.setCategoryPosition(spaceId, id, position);
        await tx.appendAudit(spaceId, userId, 'CATEGORY_ORDER_CHANGED', spaceId, 'Sắp xếp danh mục',
          { before, after: categoryIds });
      }
      return tx.listCategories(spaceId);
    });
  }

  moveChannel(spaceId, userId, channelId, categoryId) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireManager(access);
      if (categoryId != null) requireCategory(await tx.listCategories(spaceId), categoryId);
      const active = await tx.listChannels(spaceId);
      const channel = active.find((item) => item.id === channelId);
      assert(channel, 404, 'CHANNEL_NOT_FOUND', 'Không tìm thấy kênh đang hoạt động');
      const before = { categoryId: categoryIdOf(channel), position: channel.position ?? 0 };
      if (before.categoryId === categoryId) return { ...channel, ...before };
      const position = nextChannelPosition(await tx.listChannels(spaceId, { includeArchived: true }), categoryId);
      await tx.setChannelCategory(spaceId, channelId, categoryId, position);
      await tx.appendAudit(spaceId, userId, 'CHANNEL_CATEGORY_CHANGED', channelId, 'Chuyển danh mục kênh #' + channel.name,
        { before, after: { categoryId, position }, conversationId: channel.conversationId });
      return { ...channel, categoryId, position };
    });
  }

  reorderChannels(spaceId, userId, { categoryId, channelIds }) {
    return this.spaces.inSpace(spaceId, userId, async (tx, _space, access) => {
      requireManager(access);
      if (categoryId != null) requireCategory(await tx.listCategories(spaceId), categoryId);
      const channels = (await tx.listChannels(spaceId)).filter((ch) => categoryIdOf(ch) === categoryId);
      const before = channels.map((item) => item.id);
      assert(channelIds.length === before.length && new Set(channelIds).size === channelIds.length
        && channelIds.every((id) => before.includes(id)), 409, 'CHANNEL_ORDER_STALE',
      'Danh sách kênh đã thay đổi. Tải lại trước khi sắp xếp.');
      if (!sameOrder(before, channelIds)) {
        for (const [position, id] of channelIds.entries()) await tx.setChannelPosition(spaceId, id, position);
        await tx.appendAudit(spaceId, userId, 'CHANNEL_ORDER_CHANGED', spaceId, 'Sắp xếp kênh trong danh mục',
          { categoryId, before, after: channelIds });
      }
      return { categoryId, channelIds };
    });
  }
}
