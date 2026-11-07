export function splitSqlStatements(source) {
  const statements = [];
  let delimiter = ';';
  let buffer = '';
  for (const line of source.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (trimmed.startsWith('--') || trimmed.length === 0) {
      continue;
    }
    if (/^DELIMITER\s+/i.test(trimmed)) {
      delimiter = trimmed.replace(/^DELIMITER\s+/i, '');
      continue;
    }
    buffer += `${line}\n`;
    if (trimmed.endsWith(delimiter)) {
      const end = buffer.lastIndexOf(delimiter);
      const statement = buffer.slice(0, end).trim();
      if (statement) statements.push(statement);
      buffer = '';
    }
  }
  if (buffer.trim()) statements.push(buffer.trim());
  return statements;
}
