package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.security.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class AuditService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String INSERT_SQL = """
            INSERT INTO audit_log
                (occurred_at, user_id, user_email, action, entity_type, entity_id, case_id, details, ip_address)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::inet)
            """;

    private final JdbcTemplate jdbcTemplate;

    public AuditService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public enum Action {
        LOGIN_SUCCESS,
        LOGIN_FAILURE,
        LOGOUT,
        PASSWORD_CHANGE,
        PASSWORD_RESET_REQUESTED,
        PASSWORD_RESET_COMPLETED,
        SIGNING_KEY_UPDATED,
        TERMS_ACCEPTED,
        USER_INVITED,
        USER_INVITE_RESENT,
        USER_INVITE_REVOKED,
        USER_REMOVED,
        USER_UPDATED,
        DEPARTMENT_CREATED,
        DEPARTMENT_DELETED,
        ROLE_PERMISSIONS_UPDATED,
        CASE_CREATED,
        CASE_UPDATED,
        CASE_MEMBER_ADDED,
        CASE_MEMBER_REMOVED,
        CASE_MEMBER_UPDATED,
        DOCUMENT_CREATED,
        DOCUMENT_UPDATED,
        DOCUMENT_VERSION_UPLOADED,
        DOCUMENT_DOWNLOADED,
        DOCUMENT_VERIFIED,
        DOCUMENT_SIGNED,
        DOCUMENT_SHARED,
        DOCUMENT_SHARE_REVOKED,
        DOCUMENT_COMMENT_ADDED,
        APPROVAL_REQUESTED,
        APPROVAL_APPROVED,
        APPROVAL_REJECTED,
        LEGAL_HOLD_PLACED,
        LEGAL_HOLD_RELEASED,
        ACCESS_DENIED,
        DECRYPTION_FAILED,
        INTEGRITY_CHECK_PASSED,
        INTEGRITY_CHECK_FAILED,
        RETENTION_POLICY_CREATED,
        RETENTION_POLICY_UPDATED
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(Action action, UUID userId, String userEmail, UUID entityId, UUID caseId,
                    Map<String, Object> details, String ipAddress) {
        insertAudit(action, userId, userEmail, entityTypeFromAction(action), entityId, caseId, details, ipAddress);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(Action action, UUID userId, String userEmail, String entityType, UUID entityId, UUID caseId,
                    Map<String, Object> details, String ipAddress) {
        insertAudit(action, userId, userEmail, entityType, entityId, caseId, details, ipAddress);
    }

    private void insertAudit(Action action, UUID userId, String userEmail, String entityType, UUID entityId,
                             UUID caseId, Map<String, Object> details, String ipAddress) {
        jdbcTemplate.update(INSERT_SQL,
                OffsetDateTime.now(ZoneOffset.UTC),
                userId,
                userEmail,
                action.name(),
                entityType != null ? entityType : "SYSTEM",
                entityId,
                caseId,
                details != null ? toJson(details) : "{}",
                ClientIpResolver.sanitize(ipAddress)
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logAuthFailure(UUID userId, String identifier, HttpServletRequest request, String reason) {
        logAuthFailure(userId, identifier, identifier, request, reason);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logAuthFailure(UUID userId, String userEmail, String identifier,
                               HttpServletRequest request, String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        details.put("identifier", identifier);
        insertAudit(Action.LOGIN_FAILURE, userId, userEmail, "USER", userId, null, details,
                ClientIpResolver.resolve(request));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logAccessDenied(UUID userId, String userEmail, UUID entityId, UUID caseId,
                                String entityType, String reason, HttpServletRequest request) {
        logAccessDenied(userId, userEmail, entityId, caseId, entityType, reason,
                ClientIpResolver.resolve(request));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logAccessDenied(UUID userId, String userEmail, UUID entityId, UUID caseId,
                                String entityType, String reason, String ipAddress) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        insertAudit(Action.ACCESS_DENIED, userId, userEmail,
                entityType != null ? entityType : "SYSTEM", entityId, caseId, details, ipAddress);
    }

    private String entityTypeFromAction(Action action) {
        return switch (action) {
            case LOGIN_SUCCESS, LOGIN_FAILURE, LOGOUT, PASSWORD_CHANGE,
                 PASSWORD_RESET_REQUESTED, PASSWORD_RESET_COMPLETED,
                 SIGNING_KEY_UPDATED, TERMS_ACCEPTED,
                 USER_INVITED, USER_INVITE_RESENT, USER_INVITE_REVOKED, USER_REMOVED, USER_UPDATED -> "USER";
            case DEPARTMENT_CREATED, DEPARTMENT_DELETED -> "DEPARTMENT";
            case ROLE_PERMISSIONS_UPDATED -> "ROLE_PERMISSION";
            case CASE_CREATED, CASE_UPDATED, CASE_MEMBER_ADDED, CASE_MEMBER_REMOVED, CASE_MEMBER_UPDATED -> "CASE";
            case DOCUMENT_CREATED, DOCUMENT_UPDATED, DOCUMENT_VERSION_UPLOADED, DOCUMENT_DOWNLOADED,
                 DOCUMENT_VERIFIED, DOCUMENT_SIGNED, DOCUMENT_SHARED, DOCUMENT_SHARE_REVOKED,
                 DOCUMENT_COMMENT_ADDED, DECRYPTION_FAILED, INTEGRITY_CHECK_PASSED,
                 INTEGRITY_CHECK_FAILED -> "DOCUMENT";
            case APPROVAL_REQUESTED, APPROVAL_APPROVED, APPROVAL_REJECTED -> "APPROVAL";
            case LEGAL_HOLD_PLACED, LEGAL_HOLD_RELEASED -> "LEGAL_HOLD";
            case RETENTION_POLICY_CREATED, RETENTION_POLICY_UPDATED -> "RETENTION_POLICY";
            case ACCESS_DENIED -> "SYSTEM";
        };
    }

    private String toJson(Map<String, Object> map) {
        try {
            return OBJECT_MAPPER.writeValueAsString(map);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to serialize audit details", ex);
        }
    }
}
