package com.legaldms.dmsbackend.web.role;

import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.security.ClientIpResolver;
import com.legaldms.dmsbackend.security.UserPrincipal;
import com.legaldms.dmsbackend.service.RolePermissionService;
import com.legaldms.dmsbackend.web.CurrentUser;
import com.legaldms.dmsbackend.web.dto.RolePermissionResponse;
import com.legaldms.dmsbackend.web.dto.UpdateRolePermissionRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/roles/permissions")
@PreAuthorize("hasRole('ADMIN')")
public class RolePermissionController {

    private final RolePermissionService rolePermissionService;

    public RolePermissionController(RolePermissionService rolePermissionService) {
        this.rolePermissionService = rolePermissionService;
    }

    @GetMapping
    public List<RolePermissionResponse> listAll() {
        return rolePermissionService.listAll();
    }

    @PutMapping("/{role}")
    public RolePermissionResponse update(@PathVariable UserRole role,
                                       @RequestBody UpdateRolePermissionRequest request,
                                       Authentication authentication,
                                       HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        return rolePermissionService.update(
                role,
                request,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest)
        );
    }
}
