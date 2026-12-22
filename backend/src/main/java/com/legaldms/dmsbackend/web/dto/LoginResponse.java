package com.legaldms.dmsbackend.web.dto;

import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record LoginResponse(
        String token,
        OffsetDateTime expiresAt,
        UserDto user,
        boolean legalAccepted
) {
    public record UserDto(
            UUID id,
            String fullName,
            String email,
            UserRole role,
            String department,
            UserStatus status,
            boolean twoFactorEnabled,
            String keyFingerprint,
            Map<String, Boolean> permissions
    ) {
        public static UserDto from(User user) {
            return from(user, null);
        }

        public static UserDto from(User user, Map<String, Boolean> permissions) {
            String department = user.getDepartment() != null ? user.getDepartment().getName() : null;
            return new UserDto(
                    user.getId(),
                    user.getFullName(),
                    user.getEmail(),
                    user.getRole(),
                    department,
                    user.getStatus(),
                    user.getTwoFactorEnabled() != null && user.getTwoFactorEnabled(),
                    user.getKeyFingerprint(),
                    permissions
            );
        }
    }
}
