package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.domain.RolePermission;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.repository.RolePermissionRepository;
import com.legaldms.dmsbackend.web.dto.RolePermissionResponse;
import com.legaldms.dmsbackend.web.dto.UpdateRolePermissionRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RolePermissionServiceTest {

    private RolePermissionRepository repository;
    private AuditService auditService;
    private RolePermissionService service;

    @BeforeEach
    void setUp() {
        repository = mock(RolePermissionRepository.class);
        auditService = mock(AuditService.class);
        service = new RolePermissionService(repository, auditService);
    }

    @Test
    void adminAlwaysHasFullAccessAndCannotBeModified() {
        RolePermissionResponse admin = service.getForRole(UserRole.ADMIN);
        assertThat(admin.locked()).isTrue();
        assertThat(admin.canCreateCase()).isTrue();
        assertThat(admin.canApprove()).isTrue();
        assertThat(admin.canViewAudit()).isTrue();
        assertThat(admin.canViewReports()).isTrue();
        assertThat(admin.canManageUsers()).isTrue();
        assertThat(admin.canManageRetention()).isTrue();
        assertThat(admin.canManageDepartments()).isTrue();
        assertThat(admin.globalReadAccess()).isTrue();

        assertThatThrownBy(() -> service.update(
                UserRole.ADMIN,
                new UpdateRolePermissionRequest(false, null, null, null, null, null, null, null),
                UUID.randomUUID(),
                "admin@example.test",
                "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("locked");
    }

    @Test
    void updatingNonAdminRolePersistsAndLogsAudit() {
        RolePermission existing = RolePermission.defaultsFor(UserRole.PROSECUTOR);
        when(repository.findById(UserRole.PROSECUTOR)).thenReturn(Optional.of(existing));
        when(repository.save(any(RolePermission.class))).thenAnswer(inv -> inv.getArgument(0));

        UUID actorId = UUID.randomUUID();
        RolePermissionResponse updated = service.update(
                UserRole.PROSECUTOR,
                new UpdateRolePermissionRequest(null, null, true, null, null, null, null, null),
                actorId,
                "admin@example.test",
                "127.0.0.1");

        assertThat(updated.canViewAudit()).isTrue();
        verify(auditService).log(
                eq(AuditService.Action.ROLE_PERMISSIONS_UPDATED),
                eq(actorId),
                eq("admin@example.test"),
                isNull(),
                isNull(),
                any(),
                eq("127.0.0.1"));
    }
}
