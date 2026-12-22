package com.legaldms.dmsbackend.security;

import com.legaldms.dmsbackend.domain.Case;
import com.legaldms.dmsbackend.domain.CaseMember;
import com.legaldms.dmsbackend.domain.Document;
import com.legaldms.dmsbackend.domain.DocumentShare;
import com.legaldms.dmsbackend.domain.RolePermission;
import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.AccessLevel;
import com.legaldms.dmsbackend.domain.enums.ClassificationLevel;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.repository.CaseMemberRepository;
import com.legaldms.dmsbackend.repository.DocumentShareRepository;
import com.legaldms.dmsbackend.service.RolePermissionService;
import com.legaldms.dmsbackend.web.dto.RolePermissionResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * Single place for Infoveri's case, document, approval and administration
 * authorization rules.
 */
@Component
public class AccessPolicy {

    private final CaseMemberRepository caseMemberRepository;
    private final DocumentShareRepository documentShareRepository;
    private final RolePermissionService rolePermissionService;

    public AccessPolicy(CaseMemberRepository caseMemberRepository, DocumentShareRepository documentShareRepository) {
        this(caseMemberRepository, documentShareRepository, null);
    }

    @Autowired
    public AccessPolicy(CaseMemberRepository caseMemberRepository,
                        DocumentShareRepository documentShareRepository,
                        RolePermissionService rolePermissionService) {
        this.caseMemberRepository = caseMemberRepository;
        this.documentShareRepository = documentShareRepository;
        this.rolePermissionService = rolePermissionService;
    }

    private RolePermissionResponse permissionsFor(User user) {
        if (user == null || user.getRole() == null) {
            return null;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return RolePermissionResponse.from(RolePermission.defaultsFor(UserRole.ADMIN));
        }
        if (rolePermissionService != null) {
            return rolePermissionService.getForRole(user.getRole());
        }
        return RolePermissionResponse.from(RolePermission.defaultsFor(user.getRole()));
    }

    private User extractUser(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal) {
            return principal.getUser();
        }
        return null;
    }

    // ==================== CASE ACCESS ====================

    /**
     * ADMIN always has global read access; other roles depend on their IAM
     * role permission configuration (AUDITOR defaults to true).
     */
    public boolean hasGlobalReadAccess(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.globalReadAccess();
    }

    /**
     * Whether the user's role may open new cases.
     */
    public boolean canCreateCase(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canCreateCase();
    }

    public boolean canAccessCase(User user, Case caseEntity) {
        if (user == null || caseEntity == null) {
            return false;
        }
        if (hasGlobalReadAccess(user)) {
            return true;
        }
        if (isLeadOfficer(user, caseEntity)) {
            return true;
        }
        return caseMemberRepository.findByCaseEntityAndUser(caseEntity, user).isPresent();
    }

    public AccessLevel getCaseAccessLevel(User user, Case caseEntity) {
        if (!canAccessCase(user, caseEntity)) {
            return null;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return AccessLevel.EDIT;
        }
        if (isLeadOfficer(user, caseEntity)) {
            return AccessLevel.EDIT;
        }
        Optional<CaseMember> membership = caseMemberRepository.findByCaseEntityAndUser(caseEntity, user);
        if (membership.isPresent()) {
            return membership.get().getAccess();
        }
        if (hasGlobalReadAccess(user)) {
            return AccessLevel.VIEW;
        }
        return null;
    }

    public boolean canUploadToCase(User user, Case caseEntity) {
        AccessLevel level = getCaseAccessLevel(user, caseEntity);
        return level == AccessLevel.UPLOAD || level == AccessLevel.EDIT;
    }

    public boolean canEditCaseMetadata(User user, Case caseEntity) {
        return getCaseAccessLevel(user, caseEntity) == AccessLevel.EDIT;
    }

    public boolean canManageCaseMembers(User user, Case caseEntity) {
        return getCaseAccessLevel(user, caseEntity) == AccessLevel.EDIT;
    }

    public boolean canRequestApproval(User user, Case caseEntity) {
        return getCaseAccessLevel(user, caseEntity) == AccessLevel.EDIT;
    }

    // ==================== DOCUMENT ACCESS ====================

    /**
     * A user can read a document through case access (subject to the SECRET
     * classification gate) or through an active share, even without case access.
     */
    public boolean canAccessDocument(User user, Document document) {
        if (user == null || document == null) {
            return false;
        }

        if (hasCaseDocumentAccess(user, document)) {
            return true;
        }
        return hasActiveShare(user, document, null);
    }

    public boolean canViewDocument(User user, Document document) {
        return canAccessDocument(user, document);
    }

    /**
     * Whether the user may see SECRET documents in a case: ADMIN, AUDITOR,
     * lead officer, or an EDIT-level case member. Used to filter case
     * document listings before they are paged.
     */
    public boolean canAccessSecretDocuments(User user, Case caseEntity) {
        if (user == null || caseEntity == null || !canAccessCase(user, caseEntity)) {
            return false;
        }
        if (hasGlobalReadAccess(user)) {
            return true;
        }
        if (isLeadOfficer(user, caseEntity)) {
            return true;
        }
        return caseMemberRepository.findByCaseEntityAndUser(caseEntity, user)
                .map(m -> m.getAccess() == AccessLevel.EDIT)
                .orElse(false);
    }

    public boolean canCommentOnDocument(User user, Document document) {
        if (user == null || document == null) {
            return false;
        }

        if (hasCaseDocumentAccess(user, document) && hasCommentLevel(user, document)) {
            return true;
        }
        return hasActiveShare(user, document, AccessLevel.COMMENT);
    }

    public boolean canUploadDocumentVersion(User user, Document document) {
        if (user == null || document == null || !canAccessDocument(user, document)) {
            return false;
        }
        AccessLevel level = getCaseAccessLevel(user, document.getCaseEntity());
        return level == AccessLevel.UPLOAD || level == AccessLevel.EDIT;
    }

    public boolean canEditDocumentMetadata(User user, Document document) {
        if (user == null || document == null || !canAccessDocument(user, document)) {
            return false;
        }
        return getCaseAccessLevel(user, document.getCaseEntity()) == AccessLevel.EDIT;
    }

    public boolean canManageDocumentShares(User user, Document document) {
        return canEditDocumentMetadata(user, document);
    }

    public boolean canManageLegalHold(User user, Document document) {
        return canEditDocumentMetadata(user, document);
    }

    private boolean hasCaseDocumentAccess(User user, Document document) {
        Case caseEntity = document.getCaseEntity();
        if (caseEntity == null || !canAccessCase(user, caseEntity)) {
            return false;
        }
        return passesClassificationGate(user, caseEntity, document);
    }

    private boolean passesClassificationGate(User user, Case caseEntity, Document document) {
        ClassificationLevel classification = document.getClassification();
        if (classification == null
                || classification == ClassificationLevel.PUBLIC
                || classification == ClassificationLevel.CONFIDENTIAL) {
            return true;
        }
        if (hasGlobalReadAccess(user)) {
            return true;
        }
        if (isLeadOfficer(user, caseEntity)) {
            return true;
        }
        Optional<CaseMember> membership = caseMemberRepository.findByCaseEntityAndUser(caseEntity, user);
        return membership.filter(m -> m.getAccess() == AccessLevel.EDIT).isPresent();
    }

    private boolean hasCommentLevel(User user, Document document) {
        Case caseEntity = document.getCaseEntity();
        AccessLevel level = getCaseAccessLevel(user, caseEntity);
        return level == AccessLevel.COMMENT || level == AccessLevel.UPLOAD || level == AccessLevel.EDIT;
    }

    private boolean hasActiveShare(User user, Document document, AccessLevel requiredAccess) {
        List<DocumentShare> shares = documentShareRepository.findActiveSharesForDocument(
                document, OffsetDateTime.now(ZoneOffset.UTC));
        return shares.stream().anyMatch(share -> {
            if (share.getSharedWith() == null || !share.getSharedWith().getId().equals(user.getId())) {
                return false;
            }
            if (requiredAccess == null) {
                return true;
            }
            return share.getAccess() == requiredAccess;
        });
    }

    private boolean isLeadOfficer(User user, Case caseEntity) {
        return caseEntity.getLeadOfficer() != null
                && caseEntity.getLeadOfficer().getId() != null
                && caseEntity.getLeadOfficer().getId().equals(user.getId());
    }

    // ==================== APPROVAL ACCESS ====================

    public boolean canApprove(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canApprove();
    }

    // ==================== USER MANAGEMENT ====================

    public boolean canManageUsers(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canManageUsers();
    }

    public boolean hasManageUsersAccess(Authentication authentication) {
        return canManageUsers(extractUser(authentication));
    }

    public boolean canManageDepartments(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canManageDepartments();
    }

    public boolean hasManageDepartmentsAccess(Authentication authentication) {
        return canManageDepartments(extractUser(authentication));
    }

    public boolean canManageRetentionPolicies(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canManageRetention();
    }

    public boolean hasManageRetentionAccess(Authentication authentication) {
        return canManageRetentionPolicies(extractUser(authentication));
    }

    public boolean canViewRetentionPolicies(User user) {
        return user != null;
    }

    // ==================== AUDIT/REPORTS ====================

    public boolean canViewAuditLog(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canViewAudit();
    }

    public boolean hasAuditLogAccess(Authentication authentication) {
        return canViewAuditLog(extractUser(authentication));
    }

    public boolean canViewReports(User user) {
        if (user == null) {
            return false;
        }
        if (user.getRole() == UserRole.ADMIN) {
            return true;
        }
        RolePermissionResponse perms = permissionsFor(user);
        return perms != null && perms.canViewReports();
    }

    public boolean hasReportsAccess(Authentication authentication) {
        return canViewReports(extractUser(authentication));
    }
}
