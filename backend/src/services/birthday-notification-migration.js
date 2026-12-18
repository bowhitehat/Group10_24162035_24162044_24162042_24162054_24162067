/** Keep existing databases compatible with birthday notifications and daily deduplication. */
export async function migrateBirthdayNotificationSchema(db) {
  const [[typeColumn]] = await db.query(
    `SELECT COLUMN_TYPE AS columnType FROM information_schema.columns
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notifications' AND COLUMN_NAME = 'type'`,
  );
  if (!typeColumn?.columnType.startsWith('enum(')) {
    throw new Error('notifications.type must be an ENUM before birthday notification migration');
  }
  if (!typeColumn.columnType.includes("'BIRTHDAY'")) {
    const expanded = typeColumn.columnType.slice(0, -1) + ",'BIRTHDAY')";
    await db.query(`ALTER TABLE notifications MODIFY COLUMN type ${expanded} NOT NULL`);
  }

  const [columns] = await db.query(
    `SELECT COLUMN_NAME AS name FROM information_schema.columns
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notifications' AND COLUMN_NAME = 'dedupe_key'`,
  );
  if (!columns.length) {
    await db.query('ALTER TABLE notifications ADD COLUMN dedupe_key VARCHAR(120) NULL AFTER data_json');
  }

  const [indexes] = await db.query(
    `SELECT INDEX_NAME AS name FROM information_schema.statistics
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notifications'
       AND INDEX_NAME = 'uq_notifications_dedupe'`,
  );
  if (!indexes.length) {
    await db.query('ALTER TABLE notifications ADD UNIQUE KEY uq_notifications_dedupe (user_id, dedupe_key)');
  }
}
