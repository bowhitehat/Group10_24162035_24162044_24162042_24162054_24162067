import { randomUUID } from 'node:crypto';
import { mkdir, writeFile, unlink } from 'node:fs/promises';
import { resolve } from 'node:path';
import { assert } from '../utils/api-error.js';

export async function saveProfileImages(userService, userId, changes, origin) {
  const { avatarDataUrl, coverDataUrl, ...profile } = changes;
  const files = [];
  try {
    for (const [kind, dataUrl] of [['avatar', avatarDataUrl], ['cover', coverDataUrl]]) {
      if (dataUrl == null) continue;
      const match = /^data:image\/(jpeg|png|webp);base64,([A-Za-z0-9+/]+={0,2})$/.exec(dataUrl);
      assert(match, 422, 'INVALID_IMAGE', 'Ảnh không hợp lệ');
      const bytes = Buffer.from(match[2], 'base64');
      assert(bytes.length <= 320_000, 413, 'IMAGE_TOO_LARGE', 'Ảnh sau khi nén không được vượt quá 320 KB');
      const signatureValid = match[1] === 'jpeg' ? bytes.subarray(0, 3).equals(Buffer.from([255, 216, 255]))
        : match[1] === 'png' ? bytes.subarray(0, 8).equals(Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]))
          : bytes.toString('ascii', 0, 4) === 'RIFF' && bytes.toString('ascii', 8, 12) === 'WEBP';
      assert(signatureValid, 422, 'INVALID_IMAGE', 'Nội dung không phải ảnh hợp lệ');
      const fileName = `${userId}-${kind}-${randomUUID()}.${match[1] === 'jpeg' ? 'jpg' : match[1]}`;
      const directory = resolve(process.cwd(), 'uploads');
      await mkdir(directory, { recursive: true });
      const path = resolve(directory, fileName);
      await writeFile(path, bytes, { flag: 'wx' });
      files.push(path);
      profile[`${kind}Url`] = `${origin}/uploads/${fileName}`;
    }
    // A single database update: a failed validation never changes either photo or other fields.
    return await userService.updateMe(userId, profile);
  } catch (error) {
    await Promise.allSettled(files.map(path => unlink(path)));
    throw error;
  }
}
