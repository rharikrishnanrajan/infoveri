package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.domain.Department;
import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import com.legaldms.dmsbackend.repository.DepartmentRepository;
import com.legaldms.dmsbackend.repository.UserRepository;
import com.legaldms.dmsbackend.web.dto.InviteUserRequest;
import com.legaldms.dmsbackend.web.dto.UpdateUserRequest;
import com.legaldms.dmsbackend.web.dto.UserLookupResponse;
import com.legaldms.dmsbackend.web.dto.UserResponse;
import com.legaldms.dmsbackend.web.dto.PageResponse;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class UserAdminService {

    private static final Set<String> USER_SORT_FIELDS = Set.of(
            "fullName", "email", "badgeId", "role", "status", "createdAt", "lastLoginAt");
    private static final int LOOKUP_LIMIT = 50;

    private final UserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final UserService userService;
    private final AccountLockService accountLockService;
    private final AuditService auditService;

    public UserAdminService(UserRepository userRepository,
                            DepartmentRepository departmentRepository,
                            UserService userService,
                            AccountLockService accountLockService,
                            AuditService auditService) {
        this.userRepository = userRepository;
        this.departmentRepository = departmentRepository;
        this.userService = userService;
        this.accountLockService = accountLockService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> list(String q, UserRole role, UserStatus status, Pageable pageable) {
        Specification<User> spec = (root, query, cb) -> cb.conjunction();
        if (q != null && !q.isBlank()) {
            String pattern = likePattern(q);
            spec = spec.and((root, query, cb) -> {
                var badge = root.<String>get("badgeId");
                return cb.or(
                        cb.like(cb.lower(root.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(cb.lower(cb.coalesce(badge, "")), pattern)
                );
            });
        }
        if (role != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("role"), role));
        }
        if (status != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
        }

        Pageable sanitized = PageableSupport.sanitize(
                pageable, USER_SORT_FIELDS, Sort.by(Sort.Direction.ASC, "fullName"));
        Page<User> page = userRepository.findAll(spec, sanitized);
        return PageResponse.from(page.map(UserResponse::from));
    }

    @Transactional(readOnly = true)
    public List<UserLookupResponse> lookup(String q, UserRole role) {
        String pattern = q == null || q.isBlank() ? null : likePattern(q);
        Specification<User> spec = (root, query, cb) -> {
            Predicate predicate = cb.equal(root.get("status"), UserStatus.ACTIVE);
            if (pattern != null) {
                var badge = root.<String>get("badgeId");
                predicate = cb.and(predicate, cb.or(
                        cb.like(cb.lower(root.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(cb.lower(cb.coalesce(badge, "")), pattern)
                ));
            }
            if (role != null) {
                predicate = cb.and(predicate, cb.equal(root.get("role"), role));
            }
            return predicate;
        };

        Pageable limit = PageRequest.of(0, LOOKUP_LIMIT, Sort.by(Sort.Direction.ASC, "fullName"));
        return userRepository.findAll(spec, limit).getContent().stream()
                .map(user -> new UserLookupResponse(user.getId(), user.getFullName(), user.getRole()))
                .toList();
    }

    public UserResponse invite(InviteUserRequest request, String ipAddress) {
        return invite(request, null, null, ipAddress);
    }

    public UserResponse invite(InviteUserRequest request,
                               UUID actorId,
                               String actorEmail,
                               String ipAddress) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("Email already exists");
        }
        String badgeId = request.badgeId() == null || request.badgeId().isBlank()
                ? null : request.badgeId().trim();
        if (badgeId != null && userRepository.existsByBadgeId(badgeId)) {
            throw new ConflictException("Badge ID already exists");
        }

        Department department = null;
        if (request.departmentId() != null) {
            department = departmentRepository.findById(request.departmentId())
                    .orElseThrow(() -> new EntityNotFoundException("Department not found"));
        }

        String fullName = request.fullName().trim();
        if (fullName.isEmpty()) {
            throw new IllegalArgumentException("Full name must not be blank");
        }

        User user = new User();
        user.setEmail(email);
        user.setFullName(fullName);
        user.setRole(request.role());
        user.setDepartment(department);
        user.setBadgeId(badgeId);
        user.setStatus(UserStatus.INVITED);
        user.setTwoFactorEnabled(false);
        user.setFailedLoginCount(0);
        user = userRepository.save(user);

        userService.issueSetPasswordLink(user, "invite", ipAddress);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", user.getId().toString());
        details.put("targetEmail", user.getEmail());
        details.put("targetFullName", user.getFullName());
        details.put("role", user.getRole().name());
        if (department != null) {
            details.put("departmentId", department.getId().toString());
            details.put("departmentName", department.getName());
        }
        auditService.log(AuditService.Action.USER_INVITED,
                actorId, actorEmail, user.getId(), null, details, ipAddress);

        return UserResponse.from(user);
    }

    public void removeInvite(UUID userId, UUID actorId, String actorEmail, String ipAddress) {
        User user = userRepository.findWithDepartmentById(userId)
                .orElseThrow(() -> new EntityNotFoundException("User not found"));
        if (user.getStatus() != UserStatus.INVITED) {
            throw new ConflictException("Only pending invited users can have their invite removed");
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", user.getId().toString());
        details.put("targetEmail", user.getEmail());
        details.put("targetFullName", user.getFullName());
        details.put("role", user.getRole().name());
        details.put("previousStatus", user.getStatus().name());
        if (user.getDepartment() != null) {
            details.put("departmentId", user.getDepartment().getId().toString());
            details.put("departmentName", user.getDepartment().getName());
        }

        userRepository.delete(user);

        auditService.log(AuditService.Action.USER_INVITE_REVOKED,
                actorId, actorEmail, user.getId(), null, details, ipAddress);
    }

    public String resendInvite(UUID userId, UUID actorId, String actorEmail, String ipAddress) {
        User user = userRepository.findWithDepartmentById(userId)
                .orElseThrow(() -> new EntityNotFoundException("User not found"));
        if (user.getStatus() != UserStatus.INVITED) {
            throw new ConflictException("Only pending invited users can be re-invited");
        }

        EmailService.DeliveryOutcome delivery = userService.issueSetPasswordLink(user, "invite", ipAddress);
        String deliveryValue = delivery != null ? delivery.getAuditValue() : "failed";

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", user.getId().toString());
        details.put("targetEmail", user.getEmail());
        details.put("delivery", deliveryValue);
        auditService.log(AuditService.Action.USER_INVITE_RESENT,
                actorId, actorEmail, user.getId(), null, details, ipAddress);
        return deliveryValue;
    }

    public void removeUser(UUID userId, UUID actorId, String actorEmail, String ipAddress) {
        if (actorId != null && actorId.equals(userId)) {
            throw new ConflictException("Administrators cannot remove their own account");
        }
        User user = userRepository.findWithDepartmentById(userId)
                .orElseThrow(() -> new EntityNotFoundException("User not found"));
        if (user.getStatus() == UserStatus.ACTIVE) {
            throw new ConflictException("Disable an active user before removing them");
        }
        if (user.getRole() == UserRole.ADMIN
                && userRepository.countByRoleAndStatus(UserRole.ADMIN, UserStatus.ACTIVE) <= 1
                && user.getStatus() == UserStatus.ACTIVE) {
            throw new ConflictException("Cannot remove the last active administrator");
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", user.getId().toString());
        details.put("targetEmail", user.getEmail());
        details.put("targetFullName", user.getFullName());
        details.put("role", user.getRole().name());
        details.put("previousStatus", user.getStatus().name());
        if (user.getDepartment() != null) {
            details.put("departmentId", user.getDepartment().getId().toString());
            details.put("departmentName", user.getDepartment().getName());
        }

        AuditService.Action action = user.getStatus() == UserStatus.INVITED
                ? AuditService.Action.USER_INVITE_REVOKED
                : AuditService.Action.USER_REMOVED;

        try {
            userRepository.delete(user);
            userRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    "Cannot remove user who has authored cases, documents, or approvals; keep account disabled instead");
        }

        auditService.log(action, actorId, actorEmail, user.getId(), null, details, ipAddress);
    }

    public UserResponse update(UUID userId, UpdateUserRequest request) {
        return update(userId, request, null, null, null);
    }

    public UserResponse update(UUID userId, UpdateUserRequest request,
                               UUID actorId, String actorEmail, String ipAddress) {
        User user = userRepository.findWithDepartmentById(userId)
                .orElseThrow(() -> new EntityNotFoundException("User not found"));

        boolean isSelf = actorId != null && actorId.equals(userId);
        if (isSelf && request.role() != null && request.role() != user.getRole()) {
            throw new ConflictException("Administrators cannot change their own role");
        }
        if (isSelf && request.status() != null && request.status() != UserStatus.ACTIVE) {
            throw new ConflictException("Administrators cannot disable their own account");
        }

        boolean wasActiveAdmin = user.getRole() == UserRole.ADMIN && user.getStatus() == UserStatus.ACTIVE;
        UserRole nextRole = request.role() != null ? request.role() : user.getRole();
        UserStatus nextStatus = request.status() != null ? request.status() : user.getStatus();
        boolean willRemainActiveAdmin = nextRole == UserRole.ADMIN && nextStatus == UserStatus.ACTIVE;
        if (wasActiveAdmin && !willRemainActiveAdmin
                && userRepository.countByRoleAndStatus(UserRole.ADMIN, UserStatus.ACTIVE) <= 1) {
            throw new ConflictException("Cannot demote or disable the last active administrator");
        }

        Map<String, Object> changes = new LinkedHashMap<>();
        if (request.role() != null && request.role() != user.getRole()) {
            changes.put("previousRole", user.getRole().name());
            changes.put("role", request.role().name());
            user.setRole(request.role());
        }
        if (request.status() != null) {
            if (request.status() != user.getStatus()) {
                changes.put("previousStatus", user.getStatus().name());
                changes.put("status", request.status().name());
            }
            user.setStatus(request.status());
            if (request.status() == UserStatus.ACTIVE) {
                user.setFailedLoginCount(0);
                accountLockService.clearLock(user.getId());
            }
        }
        if (Boolean.TRUE.equals(request.clearDepartment())) {
            if (user.getDepartment() != null) {
                changes.put("previousDepartmentId", user.getDepartment().getId().toString());
                changes.put("departmentId", null);
                user.setDepartment(null);
            }
        } else if (request.departmentId() != null) {
            Department department = departmentRepository.findById(request.departmentId())
                    .orElseThrow(() -> new EntityNotFoundException("Department not found"));
            if (user.getDepartment() == null || !department.getId().equals(user.getDepartment().getId())) {
                if (user.getDepartment() != null) {
                    changes.put("previousDepartmentId", user.getDepartment().getId().toString());
                }
                changes.put("departmentId", department.getId().toString());
                user.setDepartment(department);
            }
        }
        User saved = userRepository.save(user);
        if (!changes.isEmpty()) {
            changes.put("targetUserId", saved.getId().toString());
            auditService.log(AuditService.Action.USER_UPDATED,
                    actorId, actorEmail, saved.getId(), null, changes, ipAddress);
        }
        return UserResponse.from(saved);
    }

    private String likePattern(String q) {
        return "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
    }
}
