import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { splitSqlStatements } from '../src/utils/sql.js';

describe('MySQL migration parser', () => {
  it('keeps the stored procedure as one statement', async () => {
    const source = await readFile(
      resolve(process.cwd(), '..', 'database', 'zolo_mysql.sql'),
      'utf8',
    );
    const statements = splitSqlStatements(source);
    expect(statements.some((statement) => statement.startsWith('CREATE DATABASE'))).toBe(true);
    expect(statements.some((statement) => statement.startsWith('CREATE TABLE'))).toBe(true);
    expect(statements.some((statement) => statement.includes('`user_profile_details`'))).toBe(true);
    expect(statements.some((statement) => statement.includes('`friend_preferences`'))).toBe(true);
    expect(statements.some((statement) => statement.includes('`user_privacy_extensions`'))).toBe(true);
    expect(statements.some((statement) => statement.includes('`user_reports`'))).toBe(true);
    expect(statements.some((statement) => statement.includes('`profile_share_links`'))).toBe(true);
    expect(statements.some((statement) => statement.includes('`notifications`'))).toBe(true);
    const procedure = statements.find((statement) => statement.startsWith('CREATE PROCEDURE'));
    expect(procedure).toContain('START TRANSACTION;');
    expect(procedure).toContain('COMMIT;');
    expect(procedure).toContain("SIGNAL SQLSTATE '45000'");
  });
});
