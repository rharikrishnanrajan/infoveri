package com.legaldms.dmsbackend.web;

import com.legaldms.dmsbackend.crypto.FileEncryptionException;
import com.legaldms.dmsbackend.crypto.LegacyUnencryptedFileException;
import com.legaldms.dmsbackend.crypto.UnknownEncryptionKeyException;
import com.legaldms.dmsbackend.security.CorrelationIdFilter;
import com.legaldms.dmsbackend.service.ConflictException;
import com.legaldms.dmsbackend.service.FileTooLargeException;
import com.legaldms.dmsbackend.service.RateLimitExceededException;
import com.legaldms.dmsbackend.service.UnsupportedFileTypeException;
import com.legaldms.dmsbackend.storage.StorageException;
import com.legaldms.dmsbackend.web.dto.ErrorResponse;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                          HttpServletRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new ErrorResponse.FieldError(
                        fe.getField(),
                        fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Invalid value"))
                .toList();
        return badRequest("Validation failed", request, fieldErrors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(ConstraintViolationException ex,
                                                                   HttpServletRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = ex.getConstraintViolations().stream()
                .map(cv -> new ErrorResponse.FieldError(
                        cv.getPropertyPath().toString(),
                        cv.getMessage()))
                .toList();
        return badRequest("Validation failed", request, fieldErrors);
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(EntityNotFoundException ex, HttpServletRequest request) {
        String message = ex.getMessage() != null ? ex.getMessage() : "Resource not found";
        return error(404, "Not Found", message, request, null, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
        return error(404, "Not Found", "Resource not found", request, null, null);
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorResponse> handleConflict(ConflictException ex, HttpServletRequest request) {
        String message = ex.getMessage() != null ? ex.getMessage() : "Conflict";
        return error(409, "Conflict", message, request, null, null);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex,
                                                               HttpServletRequest request) {
        String message = ex.getMessage() != null ? ex.getMessage() : "Bad request";
        return error(400, "Bad Request", message, request, null, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return error(403, "Forbidden", "Access denied", request, null, null);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ErrorResponse> handleBadCredentials(BadCredentialsException ex,
                                                              HttpServletRequest request) {
        return error(401, "Unauthorized", "Invalid credentials", request, null, null);
    }

    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<ErrorResponse> handleDisabled(DisabledException ex, HttpServletRequest request) {
        return error(403, "Forbidden", "Account is disabled", request, null, "ACCOUNT_DISABLED");
    }

    @ExceptionHandler(LockedException.class)
    public ResponseEntity<ErrorResponse> handleLocked(LockedException ex, HttpServletRequest request) {
        return error(403, "Forbidden", "Account is locked", request, null, "ACCOUNT_LOCKED");
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(AuthenticationException ex,
                                                              HttpServletRequest request) {
        return error(401, "Unauthorized", "Authentication required", request, null, null);
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ErrorResponse> handleRateLimit(RateLimitExceededException ex,
                                                         HttpServletRequest request) {
        return ResponseEntity.status(429)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(new ErrorResponse(
                        now(), 429, "Too Many Requests", "Too many requests. Try again later.",
                        request.getRequestURI(), null, "RATE_LIMIT_EXCEEDED",
                        CorrelationIdFilter.currentRequestId()
                ));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrity(DataIntegrityViolationException ex,
                                                             HttpServletRequest request) {
        if (isUniqueViolation(ex)) {
            return error(409, "Conflict", "Resource already exists", request, null, null);
        }
        log.warn("Data integrity violation on {}: {}", request.getRequestURI(),
                ex.getMostSpecificCause().getMessage());
        return error(400, "Bad Request", "Data integrity violation", request, null, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleMessageNotReadable(HttpMessageNotReadableException ex,
                                                                  HttpServletRequest request) {
        return error(400, "Bad Request", "Malformed request body", request, null, null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                            HttpServletRequest request) {
        return error(400, "Bad Request", "Invalid parameter: " + ex.getName(), request, null, null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException ex,
                                                                HttpServletRequest request) {
        return error(400, "Bad Request", "Missing parameter: " + ex.getParameterName(), request, null, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex,
                                                             HttpServletRequest request) {
        return error(413, "Payload Too Large", "File size exceeds maximum allowed (50MB)",
                request, null, "FILE_TOO_LARGE");
    }

    @ExceptionHandler(FileTooLargeException.class)
    public ResponseEntity<ErrorResponse> handleFileTooLarge(FileTooLargeException ex,
                                                            HttpServletRequest request) {
        return error(413, "Payload Too Large", "File size exceeds maximum allowed (50MB)",
                request, null, "FILE_TOO_LARGE");
    }

    @ExceptionHandler(UnsupportedFileTypeException.class)
    public ResponseEntity<ErrorResponse> handleUnsupportedFileType(UnsupportedFileTypeException ex,
                                                                   HttpServletRequest request) {
        return error(400, "Bad Request", "Unsupported file type",
                request, null, "FILE_TYPE_NOT_ALLOWED");
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ErrorResponse> handleMissingPart(MissingServletRequestPartException ex,
                                                           HttpServletRequest request) {
        return error(400, "Bad Request", "Missing request part: " + ex.getRequestPartName(),
                request, null, null);
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ErrorResponse> handleMultipart(MultipartException ex,
                                                         HttpServletRequest request) {
        return error(400, "Bad Request", "Invalid multipart request", request, null, null);
    }

    @ExceptionHandler(LegacyUnencryptedFileException.class)
    public ResponseEntity<ErrorResponse> handleLegacyUnencryptedFile(LegacyUnencryptedFileException ex,
                                                                     HttpServletRequest request) {
        String requestId = CorrelationIdFilter.currentRequestId();
        String ref = requestId != null ? " Reference: " + requestId : "";
        log.warn("Legacy unencrypted file encountered [requestId={}] on {}",
                requestId, request.getRequestURI());
        return error(422, "Unprocessable Entity",
                "Legacy unencrypted file cannot be decrypted or verified." + ref,
                request, null, "LEGACY_UNENCRYPTED_FILE");
    }

    @ExceptionHandler(UnknownEncryptionKeyException.class)
    public ResponseEntity<ErrorResponse> handleUnknownEncryptionKey(UnknownEncryptionKeyException ex,
                                                                    HttpServletRequest request) {
        String requestId = CorrelationIdFilter.currentRequestId();
        String ref = requestId != null ? " Reference: " + requestId : "";
        log.error("Missing encryption key [requestId={}] on {}: {}",
                requestId, request.getRequestURI(), ex.getMessage());
        return error(500, "Internal Server Error",
                "Required encryption key is not configured for this file." + ref,
                request, null, "ENCRYPTION_KEY_NOT_CONFIGURED");
    }

    @ExceptionHandler(FileEncryptionException.class)
    public ResponseEntity<ErrorResponse> handleEncryptionFailure(FileEncryptionException ex,
                                                                 HttpServletRequest request) {
        String requestId = CorrelationIdFilter.currentRequestId();
        String ref = requestId != null ? " Reference: " + requestId : "";
        log.warn("File encryption/decryption failure [requestId={}] on {}: {}",
                requestId, request.getRequestURI(), ex.getClass().getSimpleName(), ex);
        return error(500, "Internal Server Error", "File processing failed." + ref, request, null, "FILE_ENCRYPTION_ERROR");
    }

    @ExceptionHandler(StorageException.class)
    public ResponseEntity<ErrorResponse> handleStorageFailure(StorageException ex,
                                                              HttpServletRequest request) {
        String requestId = CorrelationIdFilter.currentRequestId();
        String ref = requestId != null ? " Reference: " + requestId : "";
        log.error("Storage operation failed [requestId={}] on {}: upstreamStatus={}, upstreamMessage={}",
                requestId, request.getRequestURI(), ex.getUpstreamStatus(), ex.getUpstreamMessage(), ex);

        int status = ex.getClientStatus();
        String errorPhrase;
        String message;
        String code = ex.getErrorCode() != null ? ex.getErrorCode() : "STORAGE_ERROR";
        switch (status) {
            case 404 -> {
                errorPhrase = "Not Found";
                message = "The requested file was not found in storage." + ref;
            }
            case 413 -> {
                errorPhrase = "Payload Too Large";
                message = "The file exceeds the maximum allowed size." + ref;
            }
            case 415 -> {
                errorPhrase = "Unsupported Media Type";
                message = "The file type is not allowed by storage." + ref;
            }
            case 503 -> {
                errorPhrase = "Service Unavailable";
                message = "Storage service is temporarily unavailable. Please try again." + ref;
            }
            default -> {
                status = 502;
                errorPhrase = "Bad Gateway";
                message = "The file could not be stored. Please try again or contact support." + ref;
            }
        }
        return error(status, errorPhrase, message, request, null, code);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGeneric(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {}", request.getRequestURI(), ex);
        return error(500, "Internal Server Error", "An unexpected error occurred", request, null, null);
    }

    private ResponseEntity<ErrorResponse> badRequest(String message,
                                                     HttpServletRequest request,
                                                     List<ErrorResponse.FieldError> fieldErrors) {
        return ResponseEntity.badRequest().body(new ErrorResponse(
                now(), 400, "Bad Request", message, request.getRequestURI(), fieldErrors,
                null, CorrelationIdFilter.currentRequestId()
        ));
    }

    private ResponseEntity<ErrorResponse> error(int status,
                                                String error,
                                                String message,
                                                HttpServletRequest request,
                                                List<ErrorResponse.FieldError> fieldErrors,
                                                String code) {
        return ResponseEntity.status(status).body(new ErrorResponse(
                now(), status, error, message, request.getRequestURI(), fieldErrors, code,
                CorrelationIdFilter.currentRequestId()
        ));
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private boolean isUniqueViolation(DataIntegrityViolationException ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        String message = ex.getMostSpecificCause() != null
                ? ex.getMostSpecificCause().getMessage()
                : null;
        return message != null && message.toLowerCase(java.util.Locale.ROOT).contains("duplicate");
    }
}
