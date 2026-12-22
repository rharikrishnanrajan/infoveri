package com.legaldms.dmsbackend.web.retention;

import com.legaldms.dmsbackend.security.ClientIpResolver;
import com.legaldms.dmsbackend.service.DocumentService;
import com.legaldms.dmsbackend.service.RetentionPolicyService;
import com.legaldms.dmsbackend.web.CurrentUser;
import com.legaldms.dmsbackend.web.dto.AssignRetentionPolicyRequest;
import com.legaldms.dmsbackend.web.dto.DocumentDetailResponse;
import com.legaldms.dmsbackend.web.dto.RetentionPolicyRequest;
import com.legaldms.dmsbackend.web.dto.RetentionPolicyResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class RetentionPolicyController {

    private final RetentionPolicyService retentionPolicyService;
    private final DocumentService documentService;

    public RetentionPolicyController(RetentionPolicyService retentionPolicyService,
                                     DocumentService documentService) {
        this.retentionPolicyService = retentionPolicyService;
        this.documentService = documentService;
    }

    @GetMapping("/retention-policies")
    public List<RetentionPolicyResponse> list(Authentication authentication,
                                              HttpServletRequest httpRequest) {
        return retentionPolicyService.list(CurrentUser.require(authentication),
                ClientIpResolver.resolve(httpRequest));
    }

    @PostMapping("/retention-policies")
    @PreAuthorize("@accessPolicy.hasManageRetentionAccess(authentication)")
    public ResponseEntity<RetentionPolicyResponse> create(@Valid @RequestBody RetentionPolicyRequest request,
                                                          Authentication authentication,
                                                          HttpServletRequest httpRequest) {
        RetentionPolicyResponse created = retentionPolicyService.create(request,
                CurrentUser.require(authentication), ClientIpResolver.resolve(httpRequest));
        return ResponseEntity.created(URI.create("/api/retention-policies/" + created.id()))
                .body(created);
    }

    @PutMapping("/retention-policies/{id}")
    @PreAuthorize("@accessPolicy.hasManageRetentionAccess(authentication)")
    public RetentionPolicyResponse update(@PathVariable UUID id,
                                          @Valid @RequestBody RetentionPolicyRequest request,
                                          Authentication authentication,
                                          HttpServletRequest httpRequest) {
        return retentionPolicyService.update(id, request, CurrentUser.require(authentication),
                ClientIpResolver.resolve(httpRequest));
    }

    @PutMapping("/documents/{id}/retention-policy")
    public DocumentDetailResponse assignToDocument(@PathVariable UUID id,
                                                   @RequestBody(required = false) AssignRetentionPolicyRequest request,
                                                   Authentication authentication,
                                                   HttpServletRequest httpRequest) {
        return documentService.updateRetentionPolicy(id, request != null ? request.policyId() : null,
                CurrentUser.require(authentication).getId(), ClientIpResolver.resolve(httpRequest));
    }
}
