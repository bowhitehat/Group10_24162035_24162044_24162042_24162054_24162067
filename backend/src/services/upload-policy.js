import { fileTypeFromBuffer } from 'file-type';
import { open } from 'node:fs/promises';
import { ApiError } from '../utils/api-error.js';

export const storageName = /^\d+_[a-f0-9]{12}_[a-z0-9_-]*(?:\.[a-z0-9_-]+)?$/i;
export const fileLimit = 100 * 1024 ** 2;
export const dailyLimit = 5 * fileLimit;
const allowed = new Set([
  'image/jpeg', 'image/png', 'image/gif', 'image/webp', 'image/avif', 'image/heic',
  'audio/mpeg', 'audio/mp4', 'audio/aac', 'audio/webm', 'audio/ogg', 'audio/wav', 'audio/flac',
  'video/mp4', 'video/webm', 'video/quicktime', 'video/3gpp', 'video/ogg',
  'application/pdf', 'application/zip', 'text/plain',
  ...['wordprocessingml.document', 'spreadsheetml.sheet', 'presentationml.presentation']
    .map(kind => 'application/vnd.openxmlformats-officedocument.' + kind),
]);
const aliases = new Map(Object.entries({
  'audio/x-m4a': 'audio/mp4', 'audio/x-wav': 'audio/wav', 'audio/opus': 'audio/ogg',
  'image/jpg': 'image/jpeg', 'application/x-zip-compressed': 'application/zip',
}));

export async function inspectUpload(file, declaredType) {
  const handle = await open(file.path, 'r');
  const sample = async offset => {
    const buffer = Buffer.alloc(Math.min(file.size, 65536));
    const { bytesRead } = await handle.read(buffer, 0, buffer.length, offset);
    return buffer.subarray(0, bytesRead);
  };
  try {
    const head = await sample(0);
    const detected = await fileTypeFromBuffer(head).catch(() => null);
    let mime = aliases.get(detected?.mime) ?? detected?.mime;
    const claim = aliases.get(file.mimetype) ?? file.mimetype;
    // WebM and MPEG-4 can contain audio only. Android may put moov at EOF.
    if (mime === 'video/webm' && head.includes('A_OPUS') && !/V_(VP8|VP9|AV1)/.test(head.toString('latin1'))) mime = 'audio/webm';
    if (mime === 'video/mp4') {
      const tail = file.size > head.length ? await sample(file.size - head.length) : head;
      if ((head.includes('soun') || tail.includes('soun')) && !head.includes('vide') && !tail.includes('vide')) mime = 'audio/mp4';
    }
    if (!mime && (claim === 'text/plain' || (claim === 'application/octet-stream' && declaredType === 'FILE'))
        && head.length && head.length === file.size
        && !head.includes(0) && Buffer.from(head.toString()).equals(head)) mime = 'text/plain';
    if (!allowed.has(mime)) throw new ApiError(415, 'UNSUPPORTED_FILE', 'Định dạng tệp không được hỗ trợ');
    const type = ['audio', 'video', 'image'].includes(mime.split('/')[0]) ? mime.split('/')[0].toUpperCase() : 'FILE';
    if ((claim !== 'application/octet-stream' && claim !== mime) || (declaredType != null && type !== declaredType)) {
      throw new ApiError(415, 'MEDIA_TYPE_MISMATCH', 'Nội dung tệp không khớp với loại khai báo');
    }
    return { mimeType: mime, type };
  } finally { await handle.close(); }
}
