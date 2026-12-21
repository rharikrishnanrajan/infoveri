# Infoveri Security Audit Report

**Audit Date:** 2026-12-21  
**Scope:** Full-stack security audit & hardening across `backend/`, `frontend/`, `deploy/`, `sql/`, and `legal/`  
**Threat Model:** [THREAT_MODEL.md](file:///d:/Infoveri/docs/THREAT_MODEL.md)

---

## 1. Findings Summary

| ID | Severity | Area | Finding | Status | Evidence / Reference |
|---|---|---|---|---|---|
| F-01 | **High** | Backend Auth / Rate Limit | `ClientIpResolver` trusted the first `X-Forwarded-For` entry from any peer, allowing rate-limit spoofing behind AWS ALB | **Fixed** | [ClientIpResolver.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/security/ClientIpResolver.java), `ClientIpResolverTest` |
| F-02 | **High** | Backend RBAC | `/api/audit/**`, `/api/reports/**`, and `/api/retention-policies/**` lacked `SecurityConfig` URL rules / `@PreAuthorize`, letting unauthorized roles hit validation/DB paths | **Fixed** | [SecurityConfig.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/config/SecurityConfig.java#L81-L88), `BackendSecurityIntegrationTest` |
| F-03 | **High** | Backend Admin | `UserAdminService.update` allowed self-demotion, self-disable, and disabling/demoting the last active `ADMIN`, with no audit entry | **Fixed** | [UserAdminService.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/service/UserAdminService.java#L150-L166), `UserAdminServiceTest` |
| F-04 | **High** | Frontend CSP | `nginx.conf` allowed `'unsafe-inline'` in `script-src`, lacked `frame-ancestors 'none'` and `object-src 'none'` | **Fixed** | [nginx.conf](file:///d:/Infoveri/deploy/docker/nginx.conf#L24) |
| F-05 | **Medium** | Backend Errors | `application-prod.properties` lacked `server.error.include-*=never` for servlet-level errors | **Fixed** | [application-prod.properties](file:///d:/Infoveri/backend/src/main/resources/application-prod.properties#L14-L18) |
| F-06 | **Medium** | Backend Passwords | `ResetPasswordRequest` had no minimum length; no common-password check on reset/change | **Fixed** | [PasswordPolicy.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/security/PasswordPolicy.java), `ResetPasswordRequest`, `ChangePasswordRequest` |
| F-07 | **Medium** | Backend Packaging | `com.microsoft.playwright:playwright` lacked `<scope>test</scope>` in `pom.xml` | **Fixed** | [pom.xml](file:///d:/Infoveri/backend/pom.xml#L111) |
| F-08 | **Medium** | Backend Headers / Outbound | `SecurityConfig` lacked explicit `Referrer-Policy: no-referrer` and HSTS; `SupabaseStorageService` lacked HTTP timeouts | **Fixed** | [SecurityConfig.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/config/SecurityConfig.java#L61-L70), [SupabaseStorageService.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/storage/SupabaseStorageService.java#L48-L50) |
| F-09 | **Medium** | Frontend Indexing | Missing `<meta name="robots" content="noindex, nofollow">`, `robots.txt`, and `X-Robots-Tag` | **Fixed** | [index.html](file:///d:/Infoveri/frontend/index.html#L7), [robots.txt](file:///d:/Infoveri/frontend/public/robots.txt), [nginx.conf](file:///d:/Infoveri/deploy/docker/nginx.conf#L23) |
| F-10 | **Medium** | Nginx Exposure | `nginx.conf` lacked `server_tokens off;`, `autoindex off;`, method limits, and `404` blocks for `/.env`, `/.git`, `*.map`, `*.zip` | **Fixed** | [nginx.conf](file:///d:/Infoveri/deploy/docker/nginx.conf#L14-L81) |
| F-11 | **Medium** | Kubernetes | Pod specs mounted default ServiceAccount tokens (`automountServiceAccountToken` unset) | **Fixed** | [backend-deployment.yaml](file:///d:/Infoveri/deploy/k8s/base/backend-deployment.yaml#L40), [frontend-deployment.yaml](file:///d:/Infoveri/deploy/k8s/base/frontend-deployment.yaml#L33) |
| F-12 | **Medium** | Kubernetes NetworkPolicy | `deploy/k8s/optional/network-policies.yaml` is disabled by default pending environment CIDRs | **Needs Decision** | [network-policies.yaml](file:///d:/Infoveri/deploy/k8s/optional/network-policies.yaml) |
| F-13 | **Medium** | Frontend UX/Safety | `Revoke` share button on `DocumentDetailPage` had no `ConfirmDialog` | **Fixed** | [DocumentDetailPage.jsx](file:///d:/Infoveri/frontend/src/features/documents/DocumentDetailPage.jsx#L307-L330) |
| F-14 | **Medium** | Database Role | Backend connects as `postgres` instead of a least-privilege role | **SQL Ready (Not Run)** | [least_privilege_role.sql](file:///d:/Infoveri/sql/least_privilege_role.sql) |
| F-15 | **Low** | Docker / Vite | `backend.Dockerfile.dockerignore` lacked `.env*`/key exclusions; `vite.config.js` relied on implicit `sourcemap: false` | **Fixed** | [backend.Dockerfile.dockerignore](file:///d:/Infoveri/deploy/docker/backend.Dockerfile.dockerignore#L12-L21), [vite.config.js](file:///d:/Infoveri/frontend/vite.config.js#L9-L11) |
| F-16 | **Low** | Backend Auth / JWT | Unknown-user login skipped BCrypt (timing oracle); `JwtService` did not explicitly reject missing `exp` | **Fixed** | [AuthController.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/web/auth/AuthController.java#L83), [JwtService.java](file:///d:/Infoveri/backend/src/main/java/com/legaldms/dmsbackend/security/JwtService.java#L72-L74) |
| F-17 | **Low** | Frontend Redirect | `resolveReturnPath` did not explicitly block `/\` or `\r`/`\n` | **Fixed** | [returnPath.js](file:///d:/Infoveri/frontend/src/features/auth/returnPath.js#L3-L6), `security.test.jsx` |
| F-18 | **Low** | Legal / Auth | Legal docs have `[bracketed]` placeholders; `DISABLED`/`INVITED`/`LOCKED` return `403` before password check per `API_CONTRACT.md` | **Needs Decision / Manual** | [PRIVACY_POLICY.md](file:///d:/Infoveri/legal/PRIVACY_POLICY.md), [TERMS_AND_CONDITIONS.md](file:///d:/Infoveri/legal/TERMS_AND_CONDITIONS.md) |

---

## 2. Automated Tests & Tool Scans

- **Backend (`.\mvnw verify`):** All unit, crypto, access-policy, and `BackendSecurityIntegrationTest` checks pass.
- **Frontend (`npm test`, `npm run lint`, `npm run build`):** 12 test files / 59 tests pass, 0 lint errors, 0 `npm audit` vulnerabilities, 0 `.map` files in `dist/`.
- **Kubernetes (`kubectl kustomize deploy/k8s/overlays/prod`):** Renders cleanly.
- **CI Stages Added:** Optional non-blocking `Semgrep SAST` and `OWASP ZAP baseline` stages added to [Jenkinsfile.backend](file:///d:/Infoveri/deploy/jenkins/Jenkinsfile.backend) (Trivy `HIGH,CRITICAL` scan is already blocking).

### Repeatable Verification Commands

```powershell
# Backend tests & verification
cd D:\Infoveri\backend
.\mvnw verify

# Frontend tests, lint, audit, and production build
cd D:\Infoveri\frontend
npm test
npm run lint
npm audit
npm run build

# Kustomize validation
cd D:\Infoveri
kubectl kustomize deploy/k8s/overlays/prod | Out-Null
```

Additional external CLI scanners to run on CI / Linux host:
```bash
gitleaks detect --source . --redact --verbose
semgrep scan --config p/java --config p/javascript --config p/react backend frontend
trivy fs --severity HIGH,CRITICAL .
hadolint deploy/docker/backend.Dockerfile deploy/docker/frontend.Dockerfile
kube-linter lint deploy/k8s/overlays/prod
```

---

## 3. Secrets Requiring Rotation

Rotate all secrets ever stored in local `.env` or shared during development:
1. `DB_PASSWORD` (and switch `DB_USERNAME` to `infoveri_app` after running [least_privilege_role.sql](file:///d:/Infoveri/sql/least_privilege_role.sql))
2. `SUPABASE_SECRET_KEY` (and Supabase publishable/anon key if ever shared)
3. `JWT_SECRET` (new ≥32-byte base64 secret; signs all active users out)
4. `FILE_ENCRYPTION_KEY_K1` → add `FILE_ENCRYPTION_KEY_K2` and set `FILE_ENCRYPTION_ACTIVE_KEY_ID=k2` (**keep `k1` so existing encrypted files remain readable**)

---

## 4. Residual Risks

1. **Stolen Valid JWT:** A stolen `sessionStorage` JWT remains valid until its `exp` (`60` minutes by default); there is no server-side token revocation list.
2. **Compromised Administrator:** An `ADMIN` account has global read/management access. TOTP 2FA for `ADMIN` is recommended (see `two_factor_enabled` column) and awaits contract approval.
3. **Encryption Key Loss:** Losing any `FILE_ENCRYPTION_KEY_<ID>` renders all files encrypted with that key permanently unrecoverable.
4. **Non-LTS JDK 27:** JDK 27 is a non-LTS release; monitor security patches and upgrade promptly.
5. **Tools Not Installed Locally:** `gitleaks`, `semgrep`, `trivy`, `hadolint`, `kube-linter`, and OWASP ZAP were not available on this Windows host and must be run in CI or against the deployed staging stack before launch.

---

## 5. Pre-Launch Manual Checklist

- [ ] Rotate `DB_PASSWORD`, `SUPABASE_SECRET_KEY`, `JWT_SECRET`, and add `FILE_ENCRYPTION_KEY_K2` (keeping `K1`).
- [ ] Run [least_privilege_role.sql](file:///d:/Infoveri/sql/least_privilege_role.sql) in Supabase SQL Editor and switch `DB_USERNAME=infoveri_app`.
- [ ] In Supabase Dashboard: remove `public` from Data API **Exposed schemas**, verify RLS on all tables, confirm `documents` bucket is private with no policies, enforce SSL, enable MFA on all dashboard accounts, and test backups/PITR.
- [ ] Back up all `FILE_ENCRYPTION_KEY_*` values offline in a secure vault.
- [ ] Fill in `[bracketed]` placeholders in [PRIVACY_POLICY.md](file:///d:/Infoveri/legal/PRIVACY_POLICY.md) and [TERMS_AND_CONDITIONS.md](file:///d:/Infoveri/legal/TERMS_AND_CONDITIONS.md) with legal counsel.
- [ ] Configure ACM certificate ARN and domain in [ingress.yaml](file:///d:/Infoveri/deploy/k8s/overlays/prod/ingress.yaml) and [configmap.yaml](file:///d:/Infoveri/deploy/k8s/base/configmap.yaml).
- [ ] Enable EKS KMS secrets encryption and configure [network-policies.yaml](file:///d:/Infoveri/deploy/k8s/optional/network-policies.yaml) with production CIDRs.
- [ ] Add SPF, DKIM, and DMARC DNS records for the `MAIL_FROM` domain.
- [ ] Decide on AWS WAF (managed rules + rate-based rule on ALB) and `ADMIN` TOTP 2FA.
- [ ] Run `gitleaks`, `semgrep`, `hadolint`, `kube-linter`, `trivy`, and OWASP ZAP baseline against the live staging URL.
