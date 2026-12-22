package com.legaldms.dmsbackend.web.department;

import com.legaldms.dmsbackend.security.ClientIpResolver;
import com.legaldms.dmsbackend.security.UserPrincipal;
import com.legaldms.dmsbackend.service.DepartmentService;
import com.legaldms.dmsbackend.web.CurrentUser;
import com.legaldms.dmsbackend.web.dto.CreateDepartmentRequest;
import com.legaldms.dmsbackend.web.dto.DepartmentResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/departments")
public class DepartmentController {

    private final DepartmentService departmentService;

    public DepartmentController(DepartmentService departmentService) {
        this.departmentService = departmentService;
    }

    @GetMapping
    public List<DepartmentResponse> list() {
        return departmentService.list();
    }

    @PostMapping
    @PreAuthorize("@accessPolicy.hasManageDepartmentsAccess(authentication)")
    public ResponseEntity<DepartmentResponse> create(@Valid @RequestBody CreateDepartmentRequest request,
                                                     Authentication authentication,
                                                     HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        DepartmentResponse created = departmentService.create(
                request,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest));
        return ResponseEntity.created(URI.create("/api/departments/" + created.id())).body(created);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@accessPolicy.hasManageDepartmentsAccess(authentication)")
    public ResponseEntity<Void> delete(@PathVariable UUID id,
                                       Authentication authentication,
                                       HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        departmentService.delete(
                id,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }
}
