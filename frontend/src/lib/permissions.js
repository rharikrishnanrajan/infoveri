import { ACCESS_LEVELS, ROLE_NAMES } from './constants.js'

export function rolePermissions(role, serverPermissions = null) {
  if (role === ROLE_NAMES.ADMIN) {
    return {
      role,
      canCreateCase: true,
      canApprove: true,
      canViewAudit: true,
      canViewReports: true,
      canManageUsers: true,
      canManageRetention: true,
      canManageDepartments: true,
      canManageRoles: true,
      globalReadAccess: true,
    }
  }

  if (serverPermissions && typeof serverPermissions === 'object') {
    return {
      role: role ?? null,
      canCreateCase: Boolean(serverPermissions.canCreateCase),
      canApprove: Boolean(serverPermissions.canApprove),
      canViewAudit: Boolean(serverPermissions.canViewAudit),
      canViewReports: Boolean(serverPermissions.canViewReports),
      canManageUsers: Boolean(serverPermissions.canManageUsers),
      canManageRetention: Boolean(serverPermissions.canManageRetention),
      canManageDepartments: Boolean(serverPermissions.canManageDepartments),
      canManageRoles: false,
      globalReadAccess: Boolean(serverPermissions.globalReadAccess),
    }
  }

  return {
    role: role ?? null,
    canCreateCase: Boolean(role) && role !== ROLE_NAMES.AUDITOR,
    canApprove: [ROLE_NAMES.PROSECUTOR, ROLE_NAMES.COURT_CLERK].includes(role),
    canViewAudit: role === ROLE_NAMES.AUDITOR,
    canViewReports: role === ROLE_NAMES.AUDITOR,
    canManageUsers: false,
    canManageRetention: false,
    canManageDepartments: false,
    canManageRoles: false,
    globalReadAccess: role === ROLE_NAMES.AUDITOR,
  }
}

export function casePermissions(accessLevel) {
  const level = Object.values(ACCESS_LEVELS).includes(accessLevel) ? accessLevel : null
  return {
    accessLevel: level,
    canViewCase: Boolean(level),
    canComment: [ACCESS_LEVELS.COMMENT, ACCESS_LEVELS.UPLOAD, ACCESS_LEVELS.EDIT].includes(level),
    canUpload: [ACCESS_LEVELS.UPLOAD, ACCESS_LEVELS.EDIT].includes(level),
    canEdit: level === ACCESS_LEVELS.EDIT,
    canManageMembers: level === ACCESS_LEVELS.EDIT,
    canShare: level === ACCESS_LEVELS.EDIT,
    canManageLegalHold: level === ACCESS_LEVELS.EDIT,
    canRequestApproval: level === ACCESS_LEVELS.EDIT,
  }
}
