package com.legaldms.dmsbackend.web.auth;

import com.legaldms.dmsbackend.domain.RolePermission;
import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import com.legaldms.dmsbackend.security.ClientIpResolver;
import com.legaldms.dmsbackend.security.CorrelationIdFilter;
import com.legaldms.dmsbackend.security.JwtService;
import com.legaldms.dmsbackend.security.UserPrincipal;
import com.legaldms.dmsbackend.service.AccountLockService;
import com.legaldms.dmsbackend.service.AuditService;
import com.legaldms.dmsbackend.service.AuthRateLimitService;
import com.legaldms.dmsbackend.service.LegalAcceptanceService;
import com.legaldms.dmsbackend.service.RolePermissionService;
import com.legaldms.dmsbackend.service.UserService;
import com.legaldms.dmsbackend.web.dto.ErrorResponse;
import com.legaldms.dmsbackend.web.dto.ForgotPasswordRequest;
import com.legaldms.dmsbackend.web.dto.LoginRequest;
import com.legaldms.dmsbackend.web.dto.LoginResponse;
import com.legaldms.dmsbackend.web.dto.ResetPasswordRequest;
import com.legaldms.dmsbackend.web.dto.RolePermissionResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String INVALID_CREDENTIALS = "Invalid credentials";
    private static final String LOCKED_MESSAGE =
            "Account locked due to 5 failed login attempts. Try again in 15 minutes.";
    private static final PasswordEncoder TIMING_ENCODER = new BCryptPasswordEncoder();
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$10$7EqJtq98hPqEX7fNZaFWoOHiH1wQ6nK7x7R8Y5V4vR8W3M6x7c8K2";

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final UserService userService;
    private final AuditService auditService;
    private final LegalAcceptanceService legalAcceptanceService;
    private final AccountLockService accountLockService;
    private final AuthRateLimitService rateLimitService;
    private final RolePermissionService rolePermissionService;

    public AuthController(AuthenticationManager authenticationManager,
                          JwtService jwtService,
                          UserService userService,
                          AuditService auditService,
                          LegalAcceptanceService legalAcceptanceService,
                          AccountLockService accountLockService,
                          AuthRateLimitService rateLimitService) {
        this(authenticationManager, jwtService, userService, auditService,
                legalAcceptanceService, accountLockService, rateLimitService, null);
    }

    @Autowired
    public AuthController(AuthenticationManager authenticationManager,
                          JwtService jwtService,
                          UserService userService,
                          AuditService auditService,
                          LegalAcceptanceService legalAcceptanceService,
                          AccountLockService accountLockService,
                          AuthRateLimitService rateLimitService,
                          RolePermissionService rolePermissionService) {
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.userService = userService;
        this.auditService = auditService;
        this.legalAcceptanceService = legalAcceptanceService;
        this.accountLockService = accountLockService;
        this.rateLimitService = rateLimitService;
        this.rolePermissionService = rolePermissionService;
    }

    private Map<String, Boolean> permissionsFor(User user) {
        if (rolePermissionService != null) {
            return rolePermissionService.getForRole(user.getRole()).toPermissionMap();
        }
        return RolePermissionResponse.from(RolePermission.defaultsFor(user.getRole())).toPermissionMap();
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        String identifier = request.identifier().trim();
        String password = request.password();
        rateLimitService.checkLogin(ClientIpResolver.resolve(httpRequest), identifier);

        Optional<User> userOpt = userService.findByEmailOrBadgeId(identifier);
        if (userOpt.isEmpty()) {
            // Perform a dummy BCrypt check so unknown-user timing matches wrong-password timing.
            TIMING_ENCODER.matches(password, DUMMY_BCRYPT_HASH);
            auditService.logAuthFailure(null, identifier, httpRequest, "User not found");
            return error(401, "Unauthorized", INVALID_CREDENTIALS, null, LOGIN_PATH);
        }

        User user = userOpt.get();
        if (user.getStatus() == UserStatus.DISABLED) {
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest, "Account is disabled");
            return error(403, "Forbidden", "Account is disabled", "ACCOUNT_DISABLED", LOGIN_PATH);
        }
        if (user.getStatus() == UserStatus.INVITED) {
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest, "Account is not activated");
            return error(403, "Forbidden", "Account is not activated", "ACCOUNT_INVITED", LOGIN_PATH);
        }

        AccountLockService.LockStatus lockStatus = accountLockService.checkLock(user.getId());
        if (lockStatus.locked()) {
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest, "Account locked");
            return error(403, "Forbidden", LOCKED_MESSAGE, "ACCOUNT_LOCKED", LOGIN_PATH);
        }

        User authenticatedUser;
        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(identifier, password)
            );
            authenticatedUser = ((UserPrincipal) authentication.getPrincipal()).getUser();
        } catch (BadCredentialsException ex) {
            AccountLockService.LockStatus afterFailure = accountLockService.registerFailedAttempt(user.getId());
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest,
                    afterFailure.locked() ? "Account locked after failed attempts" : INVALID_CREDENTIALS);
            if (afterFailure.locked()) {
                return error(403, "Forbidden", LOCKED_MESSAGE, "ACCOUNT_LOCKED", LOGIN_PATH);
            }
            return error(401, "Unauthorized", INVALID_CREDENTIALS, null, LOGIN_PATH);
        } catch (DisabledException ex) {
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest, "Account is disabled");
            return error(403, "Forbidden", "Account is disabled", "ACCOUNT_DISABLED", LOGIN_PATH);
        } catch (LockedException ex) {
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest, "Account locked");
            return error(403, "Forbidden", LOCKED_MESSAGE, "ACCOUNT_LOCKED", LOGIN_PATH);
        } catch (AuthenticationException ex) {
            auditService.logAuthFailure(user.getId(), user.getEmail(), identifier, httpRequest, INVALID_CREDENTIALS);
            return error(401, "Unauthorized", INVALID_CREDENTIALS, null, LOGIN_PATH);
        }

        userService.recordSuccessfulLogin(authenticatedUser);

        String token = jwtService.generateAccessToken(authenticatedUser.getId(), authenticatedUser.getRole().name());
        OffsetDateTime expiresAt = OffsetDateTime.ofInstant(
                jwtService.parseToken(token).expiration().toInstant(), ZoneOffset.UTC);
        boolean legalAccepted = legalAcceptanceService.hasAcceptedCurrentVersions(authenticatedUser.getId());

        auditService.log(AuditService.Action.LOGIN_SUCCESS,
                authenticatedUser.getId(),
                authenticatedUser.getEmail(),
                authenticatedUser.getId(),
                null,
                Map.of("method", "password"),
                ClientIpResolver.resolve(httpRequest));

        return ResponseEntity.ok(new LoginResponse(
                token,
                expiresAt,
                LoginResponse.UserDto.from(authenticatedUser, permissionsFor(authenticatedUser)),
                legalAccepted
        ));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            return error(401, "Unauthorized", "Not authenticated", null, "/api/auth/me");
        }
        User user = principal.getUser();
        return ResponseEntity.ok(LoginResponse.UserDto.from(user, permissionsFor(user)));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request,
                                               HttpServletRequest httpRequest) {
        String ipAddress = ClientIpResolver.resolve(httpRequest);
        rateLimitService.checkForgotPassword(ipAddress, request.email());
        // Always return 204, whether or not the email exists.
        userService.initiatePasswordReset(request.email(), ipAddress);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request,
                                              HttpServletRequest httpRequest) {
        String ipAddress = ClientIpResolver.resolve(httpRequest);
        rateLimitService.checkResetPassword(ipAddress, request.token());
        userService.resetPassword(request.token(), request.newPassword(), ipAddress);
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<ErrorResponse> error(int status,
                                                String error,
                                                String message,
                                                String code,
                                                String path) {
        return ResponseEntity.status(status).body(new ErrorResponse(
                OffsetDateTime.now(ZoneOffset.UTC), status, error, message, path, null, code,
                CorrelationIdFilter.currentRequestId()
        ));
    }
}
