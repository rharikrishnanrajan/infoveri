package com.legaldms.dmsbackend.web.dto;

public record UpdateRolePermissionRequest(
        Boolean canCreateCase,
        Boolean canApprove,
        Boolean canViewAudit,
        Boolean canViewReports,
        Boolean canManageUsers,
        Boolean canManageRetention,
        Boolean canManageDepartments,
        Boolean globalReadAccess
) {
}
