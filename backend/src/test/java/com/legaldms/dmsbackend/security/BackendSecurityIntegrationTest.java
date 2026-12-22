package com.legaldms.dmsbackend.security;

import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import com.legaldms.dmsbackend.service.LegalAcceptanceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BackendSecurityIntegrationTest {

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/auth/login",
            "/api/auth/forgot-password",
            "/api/auth/reset-password"
    );

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @MockitoBean
    private LegalAcceptanceService legalAcceptanceService;

    @Test
    void everyMappedApiEndpointRejectsUnauthenticatedRequestsWith401() throws Exception {
        int checked = 0;
        for (Map.Entry<RequestMappingInfo, ?> entry : handlerMapping.getHandlerMethods().entrySet()) {
            Set<String> patterns = entry.getKey().getPatternValues();
            Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
            if (patterns.isEmpty()) {
                continue;
            }
            for (String pattern : patterns) {
                if (!pattern.startsWith("/api/") || PUBLIC_PATHS.contains(pattern)) {
                    continue;
                }
                String resolvedPath = pattern
                        .replace("{id}", UUID.randomUUID().toString())
                        .replace("{userId}", UUID.randomUUID().toString())
                        .replace("{versionId}", UUID.randomUUID().toString())
                        .replace("{shareId}", UUID.randomUUID().toString())
                        .replace("{role}", "PROSECUTOR");
                for (RequestMethod method : methods) {
                    HttpMethod httpMethod = HttpMethod.valueOf(method.name());
                    mockMvc.perform(MockMvcRequestBuilders.request(httpMethod, resolvedPath))
                            .andExpect(result -> assertThat(result.getResponse().getStatus())
                                    .as("%s %s without token", method, resolvedPath)
                                    .isEqualTo(401));
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThan(40);
    }

    @Test
    void actuatorHealthIsPublicWhileActuatorPrometheusRequiresAdmin() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        String clerkToken = issueAcceptedUser(UserRole.COURT_CLERK);
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clerkToken))
                .andExpect(status().isForbidden());

        String auditorToken = issueAcceptedUser(UserRole.AUDITOR);
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void nonAdminRolesCannotAccessAdminEndpoints() throws Exception {
        for (UserRole role : UserRole.values()) {
            if (role == UserRole.ADMIN) {
                continue;
            }
            String token = issueAcceptedUser(role);
            mockMvc.perform(get("/api/users")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/users/invite")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType("application/json")
                            .content("{}"))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/departments")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType("application/json")
                            .content("{}"))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/retention-policies")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType("application/json")
                            .content("{}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void nonAuditorNonAdminRolesCannotAccessAuditOrReports() throws Exception {
        for (UserRole role : UserRole.values()) {
            if (role == UserRole.ADMIN || role == UserRole.AUDITOR) {
                continue;
            }
            String token = issueAcceptedUser(role);
            mockMvc.perform(get("/api/audit")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/audit/verify")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/reports/audit.csv")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void legalGateBlocksProtectedEndpointsUntilAccepted() throws Exception {
        UUID userId = UUID.randomUUID();
        User user = activeUser(userId, UserRole.INVESTIGATING_OFFICER);
        when(userDetailsService.loadUserById(userId)).thenReturn(new UserPrincipal(user));
        when(legalAcceptanceService.hasAcceptedCurrentVersions(userId)).thenReturn(false);

        String token = jwtService.generateAccessToken(userId, user.getRole().name());

        mockMvc.perform(get("/api/cases")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LEGAL_ACCEPTANCE_REQUIRED"));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void securityHeadersAndCorsRejectionAreEnforced() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate"));

        mockMvc.perform(options("/api/cases")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden());
    }

    private String issueAcceptedUser(UserRole role) {
        UUID userId = UUID.randomUUID();
        User user = activeUser(userId, role);
        when(userDetailsService.loadUserById(userId)).thenReturn(new UserPrincipal(user));
        when(legalAcceptanceService.hasAcceptedCurrentVersions(userId)).thenReturn(true);
        return jwtService.generateAccessToken(userId, role.name());
    }

    private User activeUser(UUID id, UserRole role) {
        User user = new User();
        user.setId(id);
        user.setEmail(role.name().toLowerCase() + "@example.test");
        user.setFullName(role.name());
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        user.setTwoFactorEnabled(false);
        user.setFailedLoginCount(0);
        return user;
    }
}
