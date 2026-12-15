function activeStatus(user) {
  const expiresAt = user.statusExpiresAt ? new Date(user.statusExpiresAt) : null;
  const expired = expiresAt && expiresAt.getTime() <= Date.now();
  return {
    customStatusText: expired ? null : (user.customStatusText ?? null),
    customStatusEmoji: expired ? null : (user.customStatusEmoji ?? null),
    presenceStatus: expired ? 'ONLINE' : (user.presenceStatus ?? 'ONLINE'),
    statusExpiresAt: expired ? null : (user.statusExpiresAt ?? null),
  };
}

export function publicUser(user) {
  if (!user) {
    return null;
  }
  return {
    id: user.id,
    username: user.username,
    email: user.email,
    phone: user.phoneE164,
    displayName: user.displayName,
    avatarUrl: user.avatarUrl,
    coverUrl: user.coverUrl ?? null,
    bio: user.bio,
    dateOfBirth: user.dateOfBirth,
    gender: user.gender,
    emailVerifiedAt: user.emailVerifiedAt,
    phoneVerifiedAt: user.phoneVerifiedAt,
    lastSeenAt: user.lastSeenAt,
    createdAt: user.createdAt,
    ...activeStatus(user),
  };
}

export function publicSearchUser(user) {
  const status = activeStatus(user);
  const hidden = user.showOnlineStatus === false || status.presenceStatus === 'INVISIBLE';
  return {
    id: user.id,
    username: user.username,
    displayName: user.displayName,
    avatarUrl: user.avatarUrl,
    coverUrl: user.coverUrl ?? null,
    bio: user.bio,
    lastSeenAt: hidden ? null : user.lastSeenAt,
    ...status,
  };
}

export function canViewAudience(audience, { isSelf = false, isFriend = false } = {}) {
  if (isSelf) return true;
  if (audience === 'NOBODY') return false;
  if (audience === 'FRIENDS') return isFriend;
  return true;
}

export function applyProfilePrivacy(profile, privacy, relation = {}) {
  const result = { ...profile };
  // Discovery settings govern finding an account, not disclosure of its credentials/contact details.
  if (!relation.isSelf) {
    delete result.email;
    delete result.phone;
    delete result.emailVerifiedAt;
    delete result.phoneVerifiedAt;
  }
  if (!canViewAudience(privacy.profilePhotoAudience, relation)) {
    result.avatarUrl = null;
    result.coverUrl = null;
  }
  if (!canViewAudience(privacy.bioAudience, relation)) result.bio = null;
  if (!canViewAudience(privacy.birthDateAudience, relation)) result.dateOfBirth = null;
  if (!canViewAudience(privacy.statusAudience, relation)) {
    result.customStatusText = null;
    result.customStatusEmoji = null;
    result.statusExpiresAt = null;
  }
  return result;
}
