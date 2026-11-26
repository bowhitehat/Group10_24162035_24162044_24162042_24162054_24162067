export function rolePermissions(role) {
  const permissions = role?.permissions ?? {};
  return {
    manageChannels: Boolean(permissions.manageChannels),
    manageMembers: Boolean(permissions.manageMembers),
    // Existing Admin roles predate the explicit permission; custom roles opt in.
    manageRoles: permissions.manageRoles == null ? role?.name === 'Admin' : Boolean(permissions.manageRoles),
  };
}

export function canManageMember(space, actorId, actorRole, member, permission) {
  if (member.userId === actorId || member.userId === space.ownerId) return false;
  if (space.ownerId === actorId) return true;
  return rolePermissions(actorRole)[permission] && (member.role?.position ?? 0) < (actorRole?.position ?? 0);
}

export function canAssignRole(space, actorId, actorRole, role) {
  if (role.position >= 100) return false;
  return space.ownerId === actorId || (rolePermissions(actorRole).manageRoles
    && role.position < (actorRole?.position ?? 0));
}

export function memberCapabilities(space, actorId, actorRole, member) {
  return {
    canChangeRole: canManageMember(space, actorId, actorRole, member, 'manageRoles'),
    canRemove: canManageMember(space, actorId, actorRole, member, 'manageMembers'),
  };
}
