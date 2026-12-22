package com.legaldms.dmsbackend.web.user;

import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import com.legaldms.dmsbackend.security.ClientIpResolver;
import com.legaldms.dmsbackend.security.UserPrincipal;
import com.legaldms.dmsbackend.service.UserAdminService;
import com.legaldms.dmsbackend.web.CurrentUser;
import com.legaldms.dmsbackend.web.dto.InviteUserRequest;
import com.legaldms.dmsbackend.web.dto.PageResponse;
import com.legaldms.dmsbackend.web.dto.UpdateUserRequest;
import com.legaldms.dmsbackend.web.dto.UserLookupResponse;
import com.legaldms.dmsbackend.web.dto.UserResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserAdminService userAdminService;

    public UserController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping
    @PreAuthorize("@accessPolicy.hasManageUsersAccess(authentication)")
    public PageResponse<UserResponse> list(@RequestParam(required = false) String q,
                                           @RequestParam(required = false) UserRole role,
                                           @RequestParam(required = false) UserStatus status,
                                           Pageable pageable) {
        return userAdminService.list(q, role, status, pageable);
    }

    @GetMapping("/lookup")
    public List<UserLookupResponse> lookup(@RequestParam(required = false) String q,
                                           @RequestParam(required = false) UserRole role) {
        return userAdminService.lookup(q, role);
    }

    @PostMapping("/invite")
    @PreAuthorize("@accessPolicy.hasManageUsersAccess(authentication)")
    public ResponseEntity<UserResponse> invite(@Valid @RequestBody InviteUserRequest request,
                                               Authentication authentication,
                                               HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        UserResponse created = userAdminService.invite(
                request,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest));
        return ResponseEntity.created(URI.create("/api/users/" + created.id())).body(created);
    }

    @PostMapping("/{id}/resend-invite")
    @PreAuthorize("@accessPolicy.hasManageUsersAccess(authentication)")
    public Map<String, String> resendInvite(@PathVariable UUID id,
                                            Authentication authentication,
                                            HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        String delivery = userAdminService.resendInvite(
                id,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest));
        return Map.of("emailDelivery", delivery);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@accessPolicy.hasManageUsersAccess(authentication)")
    public ResponseEntity<Void> removeUser(@PathVariable UUID id,
                                           Authentication authentication,
                                           HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        userAdminService.removeUser(
                id,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/invite")
    @PreAuthorize("@accessPolicy.hasManageUsersAccess(authentication)")
    public ResponseEntity<Void> removeInvite(@PathVariable UUID id,
                                             Authentication authentication,
                                             HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        userAdminService.removeInvite(
                id,
                principal.getId(),
                principal.getUsername(),
                ClientIpResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}")
    @PreAuthorize("@accessPolicy.hasManageUsersAccess(authentication)")
    public UserResponse update(@PathVariable UUID id,
                               @RequestBody UpdateUserRequest request,
                               Authentication authentication,
                               HttpServletRequest httpRequest) {
        UserPrincipal principal = CurrentUser.require(authentication);
        return userAdminService.update(id, request, principal.getId(),
                principal.getUsername(), ClientIpResolver.resolve(httpRequest));
    }
}
