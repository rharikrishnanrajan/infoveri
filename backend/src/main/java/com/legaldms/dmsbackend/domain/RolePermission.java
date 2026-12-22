package com.legaldms.dmsbackend.domain;

import com.legaldms.dmsbackend.domain.enums.UserRole;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "role_permissions", schema = "public")
public class RolePermission {

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 50)
    private UserRole role;

    @Column(name = "can_create_case", nullable = false)
    private boolean canCreateCase;

    @Column(name = "can_approve", nullable = false)
    private boolean canApprove;

    @Column(name = "can_view_audit", nullable = false)
    private boolean canViewAudit;

    @Column(name = "can_view_reports", nullable = false)
    private boolean canViewReports;

    @Column(name = "can_manage_users", nullable = false)
    private boolean canManageUsers;

    @Column(name = "can_manage_retention", nullable = false)
    private boolean canManageRetention;

    @Column(name = "can_manage_departments", nullable = false)
    private boolean canManageDepartments;

    @Column(name = "global_read_access", nullable = false)
    private boolean globalReadAccess;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public RolePermission() {}

    public static RolePermission defaultsFor(UserRole role) {
        RolePermission rp = new RolePermission();
        rp.role = role;
        rp.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
        switch (role) {
            case ADMIN -> {
                rp.canCreateCase = true;
                rp.canApprove = true;
                rp.canViewAudit = true;
                rp.canViewReports = true;
                rp.canManageUsers = true;
                rp.canManageRetention = true;
                rp.canManageDepartments = true;
                rp.globalReadAccess = true;
            }
            case INVESTIGATING_OFFICER, FORENSIC_ANALYST -> rp.canCreateCase = true;
            case PROSECUTOR, COURT_CLERK -> {
                rp.canCreateCase = true;
                rp.canApprove = true;
            }
            case AUDITOR -> {
                rp.canViewAudit = true;
                rp.canViewReports = true;
                rp.globalReadAccess = true;
            }
        }
        return rp;
    }

    public UserRole getRole() {
        return role;
    }

    public void setRole(UserRole role) {
        this.role = role;
    }

    public boolean isCanCreateCase() {
        return canCreateCase;
    }

    public void setCanCreateCase(boolean canCreateCase) {
        this.canCreateCase = canCreateCase;
    }

    public boolean isCanApprove() {
        return canApprove;
    }

    public void setCanApprove(boolean canApprove) {
        this.canApprove = canApprove;
    }

    public boolean isCanViewAudit() {
        return canViewAudit;
    }

    public void setCanViewAudit(boolean canViewAudit) {
        this.canViewAudit = canViewAudit;
    }

    public boolean isCanViewReports() {
        return canViewReports;
    }

    public void setCanViewReports(boolean canViewReports) {
        this.canViewReports = canViewReports;
    }

    public boolean isCanManageUsers() {
        return canManageUsers;
    }

    public void setCanManageUsers(boolean canManageUsers) {
        this.canManageUsers = canManageUsers;
    }

    public boolean isCanManageRetention() {
        return canManageRetention;
    }

    public void setCanManageRetention(boolean canManageRetention) {
        this.canManageRetention = canManageRetention;
    }

    public boolean isCanManageDepartments() {
        return canManageDepartments;
    }

    public void setCanManageDepartments(boolean canManageDepartments) {
        this.canManageDepartments = canManageDepartments;
    }

    public boolean isGlobalReadAccess() {
        return globalReadAccess;
    }

    public void setGlobalReadAccess(boolean globalReadAccess) {
        this.globalReadAccess = globalReadAccess;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    @PrePersist
    @PreUpdate
    protected void onSave() {
        updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }
}
