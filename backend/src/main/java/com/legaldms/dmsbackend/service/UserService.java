package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.domain.PasswordResetToken;
import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import com.legaldms.dmsbackend.repository.PasswordResetTokenRepository;
import com.legaldms.dmsbackend.repository.UserRepository;
import com.legaldms.dmsbackend.security.PasswordPolicy;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);
    private static final int RESET_TOKEN_BYTES = 32;
    private static final int RESET_TOKEN_TTL_MINUTES = 30;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final AccountLockService accountLockService;
    private final NotificationService notificationService;
    private final EmailService emailService;
    private final String frontendUrl;
    private final SecureRandom secureRandom = new SecureRandom();

    public UserService(UserRepository userRepository,
                       PasswordResetTokenRepository tokenRepository,
                       PasswordEncoder passwordEncoder,
                       AuditService auditService,
                       AccountLockService accountLockService,
                       NotificationService notificationService,
                       EmailService emailService,
                       @Value("${app.frontend-url:http://localhost:5173}") String frontendUrl) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.accountLockService = accountLockService;
        this.notificationService = notificationService;
        this.emailService = emailService;
        this.frontendUrl = frontendUrl;
    }

    public User save(User user) {
        return userRepository.save(user);
    }

    public Optional<User> findByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(email);
    }

    public Optional<User> findByEmailOrBadgeId(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return Optional.empty();
        }
        String trimmed = identifier.trim();
        return userRepository.findByEmailIgnoreCaseOrBadgeId(trimmed, trimmed);
    }

    public Optional<User> findById(UUID id) {
        return userRepository.findById(id);
    }

    public User recordSuccessfulLogin(User user) {
        user.setFailedLoginCount(0);
        user.setLastLoginAt(OffsetDateTime.now(ZoneOffset.UTC));
        accountLockService.clearLock(user.getId());
        return userRepository.save(user);
    }

    public void initiatePasswordReset(String email, String ipAddress) {
        if (email == null || email.isBlank()) {
            return;
        }
        Optional<User> userOpt = userRepository.findByEmailIgnoreCase(email.trim());
        if (userOpt.isEmpty()) {
            return;
        }

        User user = userOpt.get();
        if (user.getStatus() == UserStatus.DISABLED) {
            return;
        }

        issueSetPasswordLink(user, "reset", ipAddress);
    }

    /**
     * Generates a single active set-password/reset token (only its SHA-256
     * hash is stored), delivers the link by email (or logs it in log-only
     * mode), and writes the audit entry.
     */
    public EmailService.DeliveryOutcome issueSetPasswordLink(User user, String purpose, String ipAddress) {
        tokenRepository.deleteByUserAndUsedAtIsNull(user);

        byte[] tokenBytes = new byte[RESET_TOKEN_BYTES];
        secureRandom.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);

        PasswordResetToken resetToken = new PasswordResetToken();
        resetToken.setUser(user);
        resetToken.setTokenHash(hashToken(token));
        resetToken.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(RESET_TOKEN_TTL_MINUTES));
        tokenRepository.save(resetToken);

        String link = buildResetLink(token);
        EmailService.DeliveryOutcome delivery = "invite".equals(purpose)
                ? emailService.sendInvite(user, link)
                : emailService.sendPasswordReset(user, link);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("delivery", delivery != null ? delivery.getAuditValue() : "failed");
        details.put("purpose", purpose != null ? purpose : "reset");
        details.put("expiresInMinutes", RESET_TOKEN_TTL_MINUTES);
        auditService.log(AuditService.Action.PASSWORD_RESET_REQUESTED,
                user.getId(), user.getEmail(), user.getId(), null, details, ipAddress);
        if (!"invite".equals(purpose)) {
            notificationService.create(user, NotificationService.TYPE_PASSWORD_RESET_REQUESTED,
                    "A password reset was requested for your account.", null);
        }
        return delivery != null ? delivery : EmailService.DeliveryOutcome.FAILED;
    }

    public void resetPassword(String token, String newPassword, String ipAddress) {
        if (token == null || token.isBlank() || newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("Invalid or expired reset token");
        }
        PasswordPolicy.validate(newPassword);

        String tokenHash = hashToken(token);
        PasswordResetToken resetToken = tokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new IllegalArgumentException("Invalid or expired reset token"));

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (resetToken.getUsedAt() != null
                || resetToken.getExpiresAt() == null
                || !resetToken.getExpiresAt().isAfter(now)) {
            throw new IllegalArgumentException("Invalid or expired reset token");
        }

        User user = resetToken.getUser();
        if (user.getStatus() == UserStatus.DISABLED) {
            throw new IllegalArgumentException("Invalid or expired reset token");
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        if (user.getStatus() == UserStatus.INVITED) {
            user.setStatus(UserStatus.ACTIVE);
        }
        user.setFailedLoginCount(0);
        userRepository.save(user);
        accountLockService.clearLock(user.getId());

        resetToken.setUsedAt(now);
        tokenRepository.save(resetToken);

        auditService.log(AuditService.Action.PASSWORD_RESET_COMPLETED,
                user.getId(), user.getEmail(), user.getId(), null,
                Map.of("method", "reset-password"), ipAddress);
    }

    public User updateProfile(UUID userId, String fullName) {
        User user = requireUser(userId);
        String trimmed = fullName == null ? "" : fullName.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Full name must not be blank");
        }
        user.setFullName(trimmed);
        return userRepository.save(user);
    }

    public void changePassword(UUID userId, String currentPassword, String newPassword, String ipAddress) {
        User user = requireUser(userId);
        if (currentPassword == null || user.getPasswordHash() == null
                || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("New password must not be blank");
        }
        PasswordPolicy.validate(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedLoginCount(0);
        userRepository.save(user);
        accountLockService.clearLock(user.getId());
        auditService.log(AuditService.Action.PASSWORD_CHANGE,
                user.getId(), user.getEmail(), user.getId(), null,
                Map.of("method", "profile"), ipAddress);
    }

    public User updateSigningKey(UUID userId, String publicKeyPem, String ipAddress) {
        User user = requireUser(userId);
        String pem = publicKeyPem == null ? "" : publicKeyPem.trim();
        if (pem.isEmpty()) {
            throw new IllegalArgumentException("Public key PEM must not be blank");
        }
        String fingerprint = hashToken(pem);
        user.setSigningPublicKey(pem);
        user.setKeyFingerprint(fingerprint);
        userRepository.save(user);
        auditService.log(AuditService.Action.SIGNING_KEY_UPDATED,
                user.getId(), user.getEmail(), user.getId(), null,
                Map.of("keyFingerprint", fingerprint), ipAddress);
        return user;
    }

    public User requireUser(UUID userId) {
        return userRepository.findWithDepartmentById(userId)
                .orElseThrow(() -> new EntityNotFoundException("User not found"));
    }

    private String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private String buildResetLink(String token) {
        String base = frontendUrl == null ? "" : frontendUrl.trim();
        if (base.isEmpty()) {
            base = "http://localhost:5173";
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/reset-password?token=" + token;
    }

    public void createAdminIfNotExists(String email, String password) {
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            return;
        }
        if (userRepository.count() > 0) {
            return;
        }
        User admin = new User();
        admin.setEmail(email.trim());
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setFullName("System Administrator");
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        admin.setTwoFactorEnabled(false);
        admin.setFailedLoginCount(0);
        userRepository.save(admin);
        log.info("Bootstrap administrator account created");
    }
}
