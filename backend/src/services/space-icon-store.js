import { randomUUID } from 'node:crypto';
import { mkdir, writeFile, unlink } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { assert } from '../utils/api-error.js';

// Android converts gallery formats to a square JPEG before uploading.
export function iconBytes(dataUrl) {
  const match = /^data:image\/jpeg;base64,([A-Za-z0-9+/]+={0,2})$/.exec(dataUrl ?? '');
  assert(match, 422, 'INVALID_SPACE_ICON', 'Chọn một ảnh hợp lệ cho UniSpace');
  const bytes = Buffer.from(match[1], 'base64');
  assert(bytes.toString('base64') === match[1], 422, 'INVALID_SPACE_ICON', 'Dữ liệu ảnh không hợp lệ');
  assert(bytes.length <= 320000, 413, 'SPACE_ICON_TOO_LARGE', 'Ảnh sau khi nén phải nhỏ hơn 320 KB');
  const valid = () => assert(false, 422, 'INVALID_SPACE_ICON', 'Ảnh JPEG không hợp lệ');
  if (bytes.length < 16 || bytes.readUInt16BE(0) !== 0xffd8 || bytes.readUInt16BE(bytes.length - 2) !== 0xffd9) valid();
  let offset = 2;
  let dimensions;
  while (offset + 3 < bytes.length) {
    if (bytes[offset++] !== 0xff) valid();
    while (bytes[offset] === 0xff) offset++;
    const marker = bytes[offset++];
    if (marker === 0xd9 || marker === 0x00) valid();
    if (offset + 2 > bytes.length) valid();
    const size = bytes.readUInt16BE(offset);
    if (size < 2 || offset + size > bytes.length - 2) valid();
    if ([0xc0, 0xc1, 0xc2].includes(marker)) {
      if (size < 8 || bytes[offset + 2] !== 8) valid();
      const height = bytes.readUInt16BE(offset + 3);
      const width = bytes.readUInt16BE(offset + 5);
      if (!width || !height || width > 1024 || height > 1024) valid();
      dimensions = { width, height };
    }
    if (marker === 0xda) {
      if (!dimensions || offset + size >= bytes.length - 2) valid();
      return bytes;
    }
    offset += size;
  }
  valid();
}

export class SpaceIconStore {
  constructor(directory = resolve(process.cwd(), 'uploads')) {
    this.directory = resolve(directory);
  }

  async save(spaceId, dataUrl) {
    const bytes = iconBytes(dataUrl);
    const fileName = 'space-' + spaceId + '-icon-' + randomUUID() + '.jpg';
    await mkdir(this.directory, { recursive: true });
    await writeFile(resolve(this.directory, fileName), bytes, { flag: 'wx' });
    return { fileName, iconUrl: '/uploads/' + fileName };
  }

  async remove(upload) {
    const path = resolve(this.directory, upload.fileName);
    if (dirname(path) !== this.directory || !/^space-\d+-icon-[0-9a-f-]{36}\.jpg$/.test(upload.fileName))
      throw new Error('Invalid generated icon file');
    await unlink(path);
  }
}
