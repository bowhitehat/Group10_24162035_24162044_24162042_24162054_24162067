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
    const procedure = statements.find((statement) => statement.startsWith('CREATE PROCEDURE'));
    expect(procedure).toContain('START TRANSACTION;');
    expect(procedure).toContain('COMMIT;');
    expect(procedure).toContain("SIGNAL SQLSTATE '45000'");
  });
});
