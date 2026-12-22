package com.legaldms.dmsbackend.web.audit;

import com.legaldms.dmsbackend.security.ClientIpResolver;
import com.legaldms.dmsbackend.service.AuditQueryService;
import com.legaldms.dmsbackend.web.CurrentUser;
import com.legaldms.dmsbackend.web.dto.AuditLogResponse;
import com.legaldms.dmsbackend.web.dto.AuditVerifyResponse;
import com.legaldms.dmsbackend.web.dto.PageResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.Authentication;

import java.time.OffsetDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/api/audit")
@PreAuthorize("@accessPolicy.hasAuditLogAccess(authentication)")
public class AuditController {

    private final AuditQueryService auditQueryService;

    public AuditController(AuditQueryService auditQueryService) {
        this.auditQueryService = auditQueryService;
    }

    @GetMapping
    public PageResponse<AuditLogResponse> list(
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) UUID caseId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            Pageable pageable,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        return auditQueryService.list(userId, action, caseId, from, to, pageable,
                CurrentUser.require(authentication), ClientIpResolver.resolve(httpRequest));
    }

    @GetMapping("/verify")
    public AuditVerifyResponse verify(Authentication authentication, HttpServletRequest httpRequest) {
        return auditQueryService.verify(CurrentUser.require(authentication),
                ClientIpResolver.resolve(httpRequest));
    }
}
