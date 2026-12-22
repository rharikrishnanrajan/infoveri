package com.legaldms.dmsbackend.web.dto;

import com.legaldms.dmsbackend.domain.RolePermission;
import com.legaldms.dmsbackend.domain.enums.UserRole;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

public record RolePermissionResponse(
        UserRole role,
        boolean locked,
        boolean canCreateCase,
        boolean canApprove,
        boolean canViewAudit,
        boolean canViewReports,
        boolean canManageUsers,
        boolean canManageRetention,
        boolean canManageDepartments,
        boolean globalReadAccess,
        OffsetDateTime updatedAt
) {
    public static RolePermissionResponse from(RolePermission rp) {
        boolean isAdmin = rp.getRole() == UserRole.ADMIN;
        return new RolePermissionResponse(
                rp.getRole(),
                isAdmin,
                isAdmin || rp.isCanCreateCase(),
                isAdmin || rp.isCanApprove(),
                isAdmin || rp.isCanViewAudit(),
                isAdmin || rp.isCanViewReports(),
                isAdmin || rp.isCanManageUsers(),
                isAdmin || rp.isCanManageRetention(),
                isAdmin || rp.isCanManageDepartments(),
                isAdmin || rp.isGlobalReadAccess(),
                rp.getUpdatedAt()
        );
    }

    public Map<String, Boolean> toPermissionMap() {
        Map<String, Boolean> map = new LinkedHashMap<>();
        map.put("canCreateCase", canCreateCase);
        map.put("canApprove", canApprove);
        map.put("canViewAudit", canViewAudit);
        map.put("canViewReports", canViewReports);
        map.put("canManageUsers", canManageUsers);
        map.put("canManageRetention", canManageRetention);
        map.put("canManageDepartments", canManageDepartments);
        map.put("globalReadAccess", globalReadAccess);
        return map;
    }
}
