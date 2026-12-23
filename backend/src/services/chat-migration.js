export async function migrateChatSchema(db) {
  const [[column]] = await db.query(
    `SELECT COLUMN_TYPE AS columnType FROM information_schema.columns
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'messages' AND COLUMN_NAME = 'type'`,
  );
  if (!column?.columnType.startsWith('enum(')) throw new Error('messages.type must be an ENUM before chat migration');
  if (!column.columnType.includes("'STICKER'")) {
    const expanded = column.columnType.slice(0, -1) + ",'STICKER')";
    await db.query(`ALTER TABLE messages MODIFY COLUMN type ${expanded} NOT NULL DEFAULT 'TEXT'`);
  }

  const [convCols] = await db.query(
    `SELECT COLUMN_NAME AS name FROM information_schema.columns
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'conversations'
       AND COLUMN_NAME IN ('is_locked', 'archived_at', 'theme_bg_color', 'theme_bubble_color', 'wallpaper_url')`,
  );
  const existing = new Set((convCols || []).map((c) => c.name));
  if (!existing.has('is_locked')) {
    await db.query('ALTER TABLE conversations ADD COLUMN `is_locked` BOOLEAN NOT NULL DEFAULT FALSE AFTER `created_by`');
  }
  if (!existing.has('archived_at')) {
    await db.query('ALTER TABLE conversations ADD COLUMN `archived_at` DATETIME(3) NULL AFTER `is_locked`');
  }
  if (!existing.has('theme_bg_color')) {
    await db.query('ALTER TABLE conversations ADD COLUMN `theme_bg_color` INT NULL AFTER `archived_at`');
  }
  if (!existing.has('theme_bubble_color')) {
    await db.query('ALTER TABLE conversations ADD COLUMN `theme_bubble_color` INT NULL AFTER `theme_bg_color`');
  }
  if (!existing.has('wallpaper_url')) {
    await db.query('ALTER TABLE conversations ADD COLUMN `wallpaper_url` VARCHAR(500) NULL AFTER `theme_bubble_color`');
  }
}
