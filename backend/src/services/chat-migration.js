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
}
