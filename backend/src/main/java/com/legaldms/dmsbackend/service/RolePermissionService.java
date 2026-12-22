package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.domain.RolePermission;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.repository.RolePermissionRepository;
import com.legaldms.dmsbackend.web.dto.RolePermissionResponse;
import com.legaldms.dmsbackend.web.dto.UpdateRolePermissionRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional
public class RolePermissionService {

    private final RolePermissionRepository rolePermissionRepository;
    private final AuditService auditService;

    public RolePermissionService(RolePermissionRepository rolePermissionRepository,
                                 AuditService auditService) {
        this.rolePermissionRepository = rolePermissionRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<RolePermissionResponse> listAll() {
        Map<UserRole, RolePermission> stored = new EnumMap<>(UserRole.class);
        try {
            for (RolePermission rp : rolePermissionRepository.findAll()) {
                stored.put(rp.getRole(), rp);
            }
        } catch (DataAccessException ignored) {
            // Fall back to default role matrix when schema is absent (e.g., H2 test profile).
        }
        return Arrays.stream(UserRole.values())
                .map(role -> RolePermissionResponse.from(
                        stored.getOrDefault(role, RolePermission.defaultsFor(role))))
                .toList();
    }

    @Transactional(readOnly = true)
    public RolePermissionResponse getForRole(UserRole role) {
        if (role == null) {
            return null;
        }
        if (role == UserRole.ADMIN) {
            return RolePermissionResponse.from(RolePermission.defaultsFor(UserRole.ADMIN));
        }
        try {
            RolePermission rp = rolePermissionRepository.findById(role)
                    .orElseGet(() -> RolePermission.defaultsFor(role));
            return RolePermissionResponse.from(rp);
        } catch (DataAccessException ex) {
            return RolePermissionResponse.from(RolePermission.defaultsFor(role));
        }
    }

    public RolePermissionResponse update(UserRole role,
                                       UpdateRolePermissionRequest request,
                                       UUID actorId,
                                       String actorEmail,
                                       String ipAddress) {
        if (role == UserRole.ADMIN) {
            throw new ConflictException("Administrator permissions are locked and cannot be modified");
        }

        RolePermission rp = rolePermissionRepository.findById(role)
                .orElseGet(() -> RolePermission.defaultsFor(role));

        Map<String, Object> changes = new LinkedHashMap<>();
        if (request.canCreateCase() != null && request.canCreateCase() != rp.isCanCreateCase()) {
            changes.put("canCreateCase", Map.of("from", rp.isCanCreateCase(), "to", request.canCreateCase()));
            rp.setCanCreateCase(request.canCreateCase());
        }
        if (request.canApprove() != null && request.canApprove() != rp.isCanApprove()) {
            changes.put("canApprove", Map.of("from", rp.isCanApprove(), "to", request.canApprove()));
            rp.setCanApprove(request.canApprove());
        }
        if (request.canViewAudit() != null && request.canViewAudit() != rp.isCanViewAudit()) {
            changes.put("canViewAudit", Map.of("from", rp.isCanViewAudit(), "to", request.canViewAudit()));
            rp.setCanViewAudit(request.canViewAudit());
        }
        if (request.canViewReports() != null && request.canViewReports() != rp.isCanViewReports()) {
            changes.put("canViewReports", Map.of("from", rp.isCanViewReports(), "to", request.canViewReports()));
            rp.setCanViewReports(request.canViewReports());
        }
        if (request.canManageUsers() != null && request.canManageUsers() != rp.isCanManageUsers()) {
            changes.put("canManageUsers", Map.of("from", rp.isCanManageUsers(), "to", request.canManageUsers()));
            rp.setCanManageUsers(request.canManageUsers());
        }
        if (request.canManageRetention() != null && request.canManageRetention() != rp.isCanManageRetention()) {
            changes.put("canManageRetention", Map.of("from", rp.isCanManageRetention(), "to", request.canManageRetention()));
            rp.setCanManageRetention(request.canManageRetention());
        }
        if (request.canManageDepartments() != null && request.canManageDepartments() != rp.isCanManageDepartments()) {
            changes.put("canManageDepartments", Map.of("from", rp.isCanManageDepartments(), "to", request.canManageDepartments()));
            rp.setCanManageDepartments(request.canManageDepartments());
        }
        if (request.globalReadAccess() != null && request.globalReadAccess() != rp.isGlobalReadAccess()) {
            changes.put("globalReadAccess", Map.of("from", rp.isGlobalReadAccess(), "to", request.globalReadAccess()));
            rp.setGlobalReadAccess(request.globalReadAccess());
        }

        RolePermission saved = rolePermissionRepository.save(rp);
        if (!changes.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("role", role.name());
            details.put("changes", changes);
            auditService.log(AuditService.Action.ROLE_PERMISSIONS_UPDATED,
                    actorId, actorEmail, null, null, details, ipAddress);
        }
        return RolePermissionResponse.from(saved);
    }
}
