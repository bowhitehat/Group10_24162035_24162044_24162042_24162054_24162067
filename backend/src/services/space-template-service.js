import { z } from 'zod';
import { assert } from '../utils/api-error.js';
import { rolePermissions } from './space-role-policy.js';

const permissions = z.object({
  manageChannels: z.boolean(), manageMembers: z.boolean(), manageRoles: z.boolean(),
}).strict();
const key = z.string().regex(/^[a-z][a-z0-9-]{0,49}$/);
const name = (max) => z.string().trim().min(1).max(max);
const configurationSchema = z.object({
  version: z.literal(1),
  roles: z.array(z.object({
    key, name: name(60), colorHex: z.string().regex(/^#[0-9A-Fa-f]{6}$/).nullable(), permissions,
  }).strict()).min(3).max(52),
  categories: z.array(z.object({ key, name: name(100) }).strict()).max(100),
  channels: z.array(z.object({
    name: name(100), description: z.string().max(300), type: z.enum(['TEXT', 'ANNOUNCEMENT']),
    categoryKey: key.nullable(), isPrivate: z.boolean(), defaultAccess: z.enum(['READ', 'WRITE']),
    rules: z.array(z.object({ roleKey: key, access: z.enum(['NONE', 'READ', 'WRITE']) }).strict()).max(52),
  }).strict()).min(1).max(500),
}).strict();
const flags = (manageChannels = false, manageMembers = false, manageRoles = false) =>
  ({ manageChannels, manageMembers, manageRoles });
const systemRoles = () => [
  { key: 'owner', name: 'Owner', colorHex: '#F59E0B', permissions: flags(true, true, true) },
  { key: 'admin', name: 'Admin', colorHex: '#5865F2', permissions: flags(true, true, true) },
  { key: 'member', name: 'Member', colorHex: null, permissions: flags() },
];
const normalize = (value) => value.normalize('NFC').toLowerCase();

function validateConfiguration(input) {
  const parsed = configurationSchema.safeParse(input);
  assert(parsed.success, 409, 'TEMPLATE_INVALID', 'Cấu hình mẫu không hợp lệ hoặc vượt giới hạn 100 danh mục, 500 kênh, 49 vai trò tùy chỉnh');
  const config = parsed.data;
  const unique = (items) => new Set(items).size === items.length;
  assert(unique(config.roles.map((r) => r.key)) && unique(config.roles.map((r) => normalize(r.name)))
    && unique(config.categories.map((c) => c.key)) && unique(config.categories.map((c) => normalize(c.name)))
    && unique(config.channels.map((c) => normalize(c.name))), 409, 'TEMPLATE_INVALID', 'Cấu hình mẫu có tên hoặc khóa bị trùng');
  for (const role of systemRoles()) {
    const found = config.roles.find((r) => r.key === role.key);
    assert(found?.name === role.name && Object.keys(role.permissions).every((k) => found.permissions[k] === role.permissions[k]),
      409, 'TEMPLATE_INVALID', 'Vai trò hệ thống trong mẫu không hợp lệ');
  }
  for (const channel of config.channels) {
    assert(channel.categoryKey == null || config.categories.some((c) => c.key === channel.categoryKey),
      409, 'TEMPLATE_INVALID', 'Danh mục trong mẫu không hợp lệ');
    assert(unique(channel.rules.map((r) => r.roleKey))
      && channel.rules.every((r) => config.roles.some((role) => role.key === r.roleKey)),
    409, 'TEMPLATE_INVALID', 'Quyền theo vai trò trong mẫu không hợp lệ');
  }
  return config;
}

function preset(id, title, description, categoryNames, roleNames, channelNames) {
  const categories = categoryNames.map((value, index) => ({ key: 'category-' + index, name: value }));
  const roles = systemRoles();
  roleNames.forEach((value, index) => roles.push({ key: 'role-' + index, name: value,
    colorHex: ['#15803D', '#7C3AED', '#0369A1'][index],
    permissions: index === 0 ? flags(true, true) : flags() }));
  const channels = channelNames.flatMap((names, categoryIndex) => names.map((value, index) => ({
    name: value, description: '', type: 'TEXT', categoryKey: categories[categoryIndex].key,
    isPrivate: categoryIndex === 2 && index === 1,
    defaultAccess: categoryIndex === 0 && index === 0 ? 'READ' : 'WRITE',
    rules: categoryIndex === 2 && index === 1 ? [{ roleKey: 'role-0', access: 'WRITE' }] : [],
  })));
  return { id, name: title, description, builtIn: true,
    configuration: validateConfiguration({ version: 1, roles, categories, channels }) };
}
const presets = [
  preset('classroom', 'Lớp học', 'Thông báo, học tập và trao đổi trong lớp.',
    ['Thông tin lớp', 'Học tập', 'Sinh hoạt'],
    ['Giảng viên', 'Lớp trưởng', 'Sinh viên'],
    [['thong-bao', 'lich-hoc'], ['bai-tap', 'hoi-dap'], ['tro-chuyen', 'ban-can-su']]),
  preset('club', 'CLB', 'Tổ chức hoạt động và kết nối hội viên.',
    ['Chào mừng', 'Hoạt động', 'Kết nối'],
    ['Ban chủ nhiệm', 'Điều phối viên', 'Hội viên'],
    [['noi-quy', 'gioi-thieu'], ['su-kien', 'y-tuong'], ['giao-luu', 'dieu-hanh']]),
  preset('project', 'Nhóm đồ án', 'Phân chia công việc, phát triển và kiểm thử đồ án.',
    ['Tổng quan', 'Thực hiện', 'Trao đổi'],
    ['Trưởng nhóm', 'Phát triển', 'Kiểm thử'],
    [['thong-bao', 'tai-lieu'], ['lap-trinh', 'kiem-thu'], ['thao-luan', 'truong-nhom']]),
];

function summary(template) {
  const config = template.configuration;
  const createdAt = template.createdAt instanceof Date ? template.createdAt.toISOString() : template.createdAt ?? null;
  return { id: template.builtIn ? template.id : 'saved-' + template.id,
    name: template.name, description: template.description, builtIn: Boolean(template.builtIn), createdAt,
    categoryCount: config ? config.categories.length : Number(template.categoryCount),
    channelCount: config ? config.channels.length : Number(template.channelCount),
    roleCount: config ? config.roles.length : Number(template.roleCount) };
}
function savedId(templateKey) {
  const match = /^saved-([1-9][0-9]*)$/.exec(templateKey);
  const id = match ? Number(match[1]) : 0;
  assert(Number.isSafeInteger(id) && id > 0, 404, 'TEMPLATE_NOT_FOUND', 'Không tìm thấy mẫu UniSpace');
  return id;
}

export class SpaceTemplateService {
  constructor(spaces) { this.spaces = spaces; }

  async list(userId) {
    return [...presets.map(summary), ...(await this.spaces.spaces.listTemplates(userId)).map(summary)];
  }

  async resolve(tx, userId, templateKey, forUpdate = false) {
    const builtIn = presets.find((item) => item.id === templateKey);
    const item = builtIn ?? await tx.findTemplate(userId, savedId(templateKey), forUpdate);
    assert(item, 404, 'TEMPLATE_NOT_FOUND', 'Mẫu đã bị xóa hoặc không thuộc tài khoản của bạn');
    return { ...item, configuration: validateConfiguration(item.configuration) };
  }

  async preview(userId, templateKey) {
    const item = await this.resolve(this.spaces.spaces, userId, templateKey);
    return { ...summary(item), configuration: item.configuration };
  }

  save(spaceId, userId, input) {
    return this.spaces.inSpace(spaceId, userId, async (tx, space, access) => {
      this.spaces.requireOwner(access);
      await tx.lockTemplateOwner(userId);
      assert((await tx.listTemplates(userId, true)).length < 50, 409, 'TEMPLATE_LIMIT', 'Mỗi tài khoản được lưu tối đa 50 mẫu');
      const roles = await tx.listRoles(spaceId);
      const categories = await tx.listCategories(spaceId);
      const channels = await tx.listChannels(spaceId);
      const roleKeys = new Map(roles.map((role, i) => [role.id,
        ['Owner', 'Admin', 'Member'].includes(role.name) ? role.name.toLowerCase() : 'role-' + i]));
      const categoryKeys = new Map(categories.map((c, i) => [c.id, 'category-' + i]));
      // Snapshot allowlist: no source IDs, member names, per-user grants, history or invite tokens.
      const configuration = validateConfiguration({
        version: 1,
        roles: roles.map((r) => ({ key: roleKeys.get(r.id), name: r.name, colorHex: r.colorHex ?? null,
          permissions: systemRoles().find((system) => system.key === roleKeys.get(r.id))?.permissions ?? rolePermissions(r) })),
        categories: categories.map((c) => ({ key: categoryKeys.get(c.id), name: c.name })),
        channels: channels.map((c) => ({
          name: c.name, description: c.description ?? '', type: c.type, categoryKey: categoryKeys.get(c.categoryId) ?? null,
          isPrivate: Boolean(c.isPrivate), defaultAccess: c.defaultAccess ?? 'WRITE',
          rules: (c.rules ?? []).filter((r) => r.subjectType === 'ROLE')
            .map((r) => ({ roleKey: roleKeys.get(r.subjectId), access: r.access })),
        })),
      });
      const item = await tx.createTemplate(userId, { ...input, configuration });
      await tx.appendAudit(spaceId, userId, 'TEMPLATE_SAVED', spaceId, 'Lưu mẫu UniSpace: ' + input.name,
        { templateName: input.name, categoryCount: categories.length, channelCount: channels.length, roleCount: roles.length });
      return summary(item);
    });
  }

  create(userId, templateKey, input) {
    return this.spaces.spaces.transaction(async (tx) => {
      const template = await this.resolve(tx, userId, templateKey, true);
      const config = template.configuration;
      const { space, roles: baseRoles } = await this.spaces.createBase(tx, userId, input);
      const roleIds = new Map();
      let customPosition = 49;
      for (const role of config.roles) {
        let created = baseRoles.find((r) => r.name.toLowerCase() === role.key);
        if (created) await tx.updateRole(space.id, created.id, { ...created, colorHex: role.colorHex });
        else created = await tx.createRole(space.id, { name: role.name, colorHex: role.colorHex,
          permissions: role.permissions, position: customPosition--, isDefault: false });
        roleIds.set(role.key, created.id);
      }
      const categoryIds = new Map();
      for (const [position, category] of config.categories.entries()) {
        const created = await tx.createCategory(space.id, { name: category.name, position });
        categoryIds.set(category.key, created.id);
      }
      const positions = new Map();
      for (const channel of config.channels) {
        const created = await tx.createChannel(space.id, userId, channel);
        const categoryId = categoryIds.get(channel.categoryKey) ?? null;
        const position = positions.get(categoryId) ?? 0;
        await tx.setChannelCategory(space.id, created.id, categoryId, position);
        positions.set(categoryId, position + 1);
        await tx.setChannelAccess(created.id, {
          isPrivate: channel.isPrivate, defaultAccess: channel.defaultAccess,
          rules: channel.rules.map((r) => ({ subjectType: 'ROLE', subjectId: roleIds.get(r.roleKey), access: r.access })),
        });
        await tx.setConversationMember(created.conversationId, userId, 'OWNER');
      }
      await tx.appendAudit(space.id, userId, 'SPACE_FROM_TEMPLATE', space.id, 'Tạo UniSpace từ mẫu: ' + template.name,
        { templateName: template.name, categoryCount: config.categories.length, channelCount: config.channels.length, roleCount: config.roles.length });
      return space;
    });
  }

  remove(userId, templateKey) {
    assert(!presets.some((item) => item.id === templateKey), 403, 'TEMPLATE_PROTECTED', 'Không thể xóa mẫu có sẵn');
    return this.spaces.spaces.transaction(async (tx) => {
      const item = await this.resolve(tx, userId, templateKey, true);
      await tx.deleteTemplate(userId, item.id);
      return { deleted: true };
    });
  }
}
