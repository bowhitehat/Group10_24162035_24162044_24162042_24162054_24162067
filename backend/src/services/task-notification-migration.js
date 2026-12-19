/** Preserve existing types when enabling task assignment notifications. */
export async function migrateTaskNotificationSchema(db) {
  const [[column]] = await db.query(`SELECT COLUMN_TYPE AS columnType FROM information_schema.columns
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notifications' AND COLUMN_NAME = 'type'`);
  if (!column?.columnType.startsWith('enum(')) throw new Error('notifications.type must be an ENUM');
  if (!column.columnType.includes("'TASK_ASSIGNED'")) {
    const expanded = column.columnType.slice(0, -1) + ",'TASK_ASSIGNED')";
    await db.query(`ALTER TABLE notifications MODIFY COLUMN type ${expanded} NOT NULL`);
  }
}
