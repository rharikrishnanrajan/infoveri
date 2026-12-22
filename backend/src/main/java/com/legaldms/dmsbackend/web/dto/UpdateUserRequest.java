package com.legaldms.dmsbackend.web.dto;

import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;

import java.util.UUID;

public record UpdateUserRequest(
        UserRole role,
        UserStatus status,
        UUID departmentId,
        Boolean clearDepartment
) {
    public UpdateUserRequest(UserRole role, UserStatus status, UUID departmentId) {
        this(role, status, departmentId, Boolean.FALSE);
    }
}
