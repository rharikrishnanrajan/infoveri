package com.legaldms.dmsbackend.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank(message = "Token is required")
        String token,
        @NotBlank(message = "New password is required")
        @Size(min = 12, max = 200, message = "Password must be between 12 and 200 characters")
        String newPassword
) {}
