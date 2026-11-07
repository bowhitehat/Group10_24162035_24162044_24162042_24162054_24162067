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
    bio: user.bio,
    dateOfBirth: user.dateOfBirth,
    gender: user.gender,
    emailVerifiedAt: user.emailVerifiedAt,
    phoneVerifiedAt: user.phoneVerifiedAt,
    lastSeenAt: user.lastSeenAt,
    createdAt: user.createdAt,
  };
}

export function publicSearchUser(user) {
  return {
    id: user.id,
    username: user.username,
    displayName: user.displayName,
    avatarUrl: user.avatarUrl,
    bio: user.bio,
    lastSeenAt: user.lastSeenAt,
  };
}
