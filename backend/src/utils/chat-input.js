import { z } from 'zod';

export const chatId = z.number().int().positive();
export const chatMessageInput = z.object({
  content: z.string().trim().min(1, 'Nội dung tin nhắn không được để trống').max(4000),
  clientMessageId: z.string().min(1).max(64).optional(),
  replyToMessageId: chatId.optional().nullable(),
  attachmentId: chatId.optional().nullable(),
  type: z.enum(['TEXT', 'IMAGE', 'VIDEO', 'AUDIO', 'FILE', 'STICKER']).default('TEXT'),
});
