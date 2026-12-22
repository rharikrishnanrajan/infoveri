package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import com.legaldms.dmsbackend.repository.DepartmentRepository;
import com.legaldms.dmsbackend.repository.UserRepository;
import com.legaldms.dmsbackend.web.dto.InviteUserRequest;
import com.legaldms.dmsbackend.web.dto.UpdateUserRequest;
import com.legaldms.dmsbackend.web.dto.UserResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserAdminServiceTest {

    private UserRepository userRepository;
    private DepartmentRepository departmentRepository;
    private UserService userService;
    private AccountLockService accountLockService;
    private AuditService auditService;
    private UserAdminService userAdminService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        departmentRepository = mock(DepartmentRepository.class);
        userService = mock(UserService.class);
        accountLockService = mock(AccountLockService.class);
        auditService = mock(AuditService.class);
        userAdminService = new UserAdminService(userRepository, departmentRepository, userService,
                accountLockService, auditService);
    }

    @Test
    void inviteCreatesInvitedUserAndIssuesSetPasswordLink() {
        when(userRepository.existsByEmailIgnoreCase("new.officer@example.test")).thenReturn(false);
        when(userRepository.existsByBadgeId("BADGE-7")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(UUID.randomUUID());
            return user;
        });

        UserResponse response = userAdminService.invite(new InviteUserRequest(
                " New.Officer@Example.test ", "New Officer", UserRole.INVESTIGATING_OFFICER, null, " BADGE-7 "),
                "127.0.0.1");

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertThat(saved.getEmail()).isEqualTo("new.officer@example.test");
        assertThat(saved.getBadgeId()).isEqualTo("BADGE-7");
        assertThat(saved.getRole()).isEqualTo(UserRole.INVESTIGATING_OFFICER);
        assertThat(saved.getStatus()).isEqualTo(UserStatus.INVITED);
        assertThat(saved.getPasswordHash()).isNull();
        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo(UserStatus.INVITED);
        verify(userService).issueSetPasswordLink(saved, "invite", "127.0.0.1");
    }

    @Test
    void inviteRejectsDuplicateEmailOrBadge() {
        when(userRepository.existsByEmailIgnoreCase("taken@example.test")).thenReturn(true);

        assertThatThrownBy(() -> userAdminService.invite(new InviteUserRequest(
                "taken@example.test", "Taken", UserRole.AUDITOR, null, null), "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Email already exists");
        verify(userRepository, never()).save(any());
        verify(userService, never()).issueSetPasswordLink(any(), any(), any());

        when(userRepository.existsByEmailIgnoreCase("free@example.test")).thenReturn(false);
        when(userRepository.existsByBadgeId("B-1")).thenReturn(true);
        assertThatThrownBy(() -> userAdminService.invite(new InviteUserRequest(
                "free@example.test", "Free", UserRole.AUDITOR, null, "B-1"), "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Badge ID already exists");
    }

    @Test
    void activatingUserClearsFailedLoginsAndLock() {
        User target = new User();
        target.setId(UUID.randomUUID());
        target.setEmail("target@example.test");
        target.setFullName("Target");
        target.setRole(UserRole.AUDITOR);
        target.setStatus(UserStatus.DISABLED);
        target.setFailedLoginCount(5);
        target.setTwoFactorEnabled(false);
        when(userRepository.findWithDepartmentById(target.getId())).thenReturn(Optional.of(target));
        when(userRepository.save(target)).thenReturn(target);

        UserResponse response = userAdminService.update(target.getId(),
                new UpdateUserRequest(UserRole.INVESTIGATING_OFFICER, UserStatus.ACTIVE, null));

        assertThat(response.role()).isEqualTo(UserRole.INVESTIGATING_OFFICER);
        assertThat(response.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(target.getFailedLoginCount()).isZero();
        verify(accountLockService).clearLock(target.getId());
    }

    @Test
    void adminCannotDemoteOrDisableSelfOrLastActiveAdmin() {
        UUID adminId = UUID.randomUUID();
        User admin = new User();
        admin.setId(adminId);
        admin.setEmail("admin@example.test");
        admin.setFullName("Admin");
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        admin.setTwoFactorEnabled(false);
        admin.setFailedLoginCount(0);
        when(userRepository.findWithDepartmentById(adminId)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> userAdminService.update(adminId,
                new UpdateUserRequest(UserRole.COURT_CLERK, null, null), adminId, "admin@example.test", "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("own role");

        assertThatThrownBy(() -> userAdminService.update(adminId,
                new UpdateUserRequest(null, UserStatus.DISABLED, null), adminId, "admin@example.test", "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("own account");

        UUID otherAdminId = UUID.randomUUID();
        when(userRepository.countByRoleAndStatus(UserRole.ADMIN, UserStatus.ACTIVE)).thenReturn(1L);
        assertThatThrownBy(() -> userAdminService.update(adminId,
                new UpdateUserRequest(UserRole.AUDITOR, null, null), otherAdminId, "other@example.test", "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("last active administrator");

        verify(userRepository, never()).save(any());
    }

    @Test
    void removeInviteDeletesInvitedUserAndAudits() {
        UUID actorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        User invited = new User();
        invited.setId(targetId);
        invited.setEmail("invited@example.test");
        invited.setFullName("Invited User");
        invited.setRole(UserRole.PROSECUTOR);
        invited.setStatus(UserStatus.INVITED);

        when(userRepository.findWithDepartmentById(targetId)).thenReturn(Optional.of(invited));

        userAdminService.removeInvite(targetId, actorId, "admin@example.test", "127.0.0.1");

        verify(userRepository).delete(invited);
        verify(auditService).log(
                org.mockito.ArgumentMatchers.eq(AuditService.Action.USER_INVITE_REVOKED),
                org.mockito.ArgumentMatchers.eq(actorId),
                org.mockito.ArgumentMatchers.eq("admin@example.test"),
                org.mockito.ArgumentMatchers.eq(targetId),
                org.mockito.ArgumentMatchers.isNull(),
                any(),
                org.mockito.ArgumentMatchers.eq("127.0.0.1")
        );
    }

    @Test
    void removeInviteRejectsActiveUsers() {
        UUID actorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        User active = new User();
        active.setId(targetId);
        active.setEmail("active@example.test");
        active.setFullName("Active User");
        active.setRole(UserRole.PROSECUTOR);
        active.setStatus(UserStatus.ACTIVE);

        when(userRepository.findWithDepartmentById(targetId)).thenReturn(Optional.of(active));

        assertThatThrownBy(() -> userAdminService.removeInvite(targetId, actorId, "admin@example.test", "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("invited");
        verify(userRepository, never()).delete(any(User.class));
    }
}
