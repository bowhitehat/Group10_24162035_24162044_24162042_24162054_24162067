const utc = (value) => value == null ? null : value instanceof Date ? value.toISOString()
  : value.includes('T') ? value : value.replace(' ', 'T') + 'Z';

export function hydrateJoinRequest(row) {
  const item = { ...row, answers: typeof row.answers === 'string' ? JSON.parse(row.answers) : row.answers,
    createdAt: utc(row.createdAt), expiresAt: utc(row.expiresAt), resolvedAt: utc(row.resolvedAt),
    joined: Boolean(row.joined), storedStatus: row.status };
  if (item.status === 'PENDING' && (row.archived || !row.inviteExists || row.revokedAt
    || Date.parse(item.expiresAt) <= Date.now() || Date.parse(utc(row.inviteExpiresAt)) <= Date.now()
    || row.inviteUses >= row.inviteMaxUses)) item.status = 'EXPIRED';
  return item;
}

export function publicJoinRequest(row) {
  return Object.fromEntries(['id', 'spaceId', 'spaceName', 'applicantId', 'displayName', 'username',
    'policyVersion', 'answers', 'status', 'reviewNote', 'reviewerName', 'createdAt', 'expiresAt', 'resolvedAt', 'joined']
    .map((key) => [key, row[key] ?? null]));
}
