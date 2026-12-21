# Infoveri Threat Model & Attack Surface Inventory

**Status:** Phase 0 Baseline (pre-hardening)  
**Scope:** Infoveri Legal & Investigation Document Management System (`D:\Infoveri`)  
**Components:** React SPA (`frontend/`), Spring Boot 4.2.1 / JDK 27 API (`backend/`), Supabase Postgres & Storage, AWS EKS / ALB / Docker / Jenkins (`deploy/`)

---

## 1. System Overview & Trust Boundaries

Infoveri manages highly sensitive legal and investigation records (victims, witnesses, suspects, evidence).

```
[Browser / User]
   │  HTTPS (TLS 1.2/1.3 via AWS ALB)
   ▼
[AWS ALB Ingress]
   ├── "/"    ──► [Nginx SPA Pod (port 8080, non-root)] (static JS/CSS/HTML)
   └── "/api" ──► [Spring Boot API Pod (port 8080, non-root)]
                     ├──► [Supabase Postgres (Session Pooler, sslmode=require)]
                     ├──► [Supabase Storage (REST API, private bucket `documents`, AES-256-GCM encrypted blobs)]
                     └──► [SMTP Server (STARTTLS)]
```

**Trust Boundaries:**
1. **Internet → ALB:** Untrusted external traffic; ALB terminates TLS and forwards `X-Forwarded-*` headers.
2. **ALB → Frontend Nginx:** Serves static SPA assets; no backend secrets or direct database/storage access.
3. **ALB → Backend API:** Stateless JWT (`Authorization: Bearer <token>`) authentication, `LegalGateFilter`, RBAC (`@PreAuthorize`), and per-case/document `AccessPolicy`.
4. **Backend API → Supabase Postgres:** Authenticated via `DB_USERNAME`/`DB_PASSWORD` over SSL; RLS is enabled on all tables with no public policies.
5. **Backend API → Supabase Storage:** Authenticated via `SUPABASE_SECRET_KEY` (`service_role`); stores only IVE1 AES-256-GCM encrypted blobs.
6. **CI/CD & Cluster → Production:** Jenkins builds/pushes images and updates EKS deployments; secrets are provisioned separately via `create-secrets.ps1`/`.sh` into Kubernetes `Secret` `infoveri-secrets`.

---

## 2. Entry Points & Attack Surface Inventory

### 2.1 Frontend Routes (`frontend/src/app/router.jsx`)

| Access Level | Routes | Notes |
|---|---|---|
| **Public** | `/login`, `/forgot-password`, `/reset-password`, `/terms`, `/privacy`, `/403`, `*` (404) | Reachable without JWT |
| **Authenticated (Pre-Legal)** | `/accept-terms` | Requires JWT; gated by `AcceptTermsRoute` |
| **Authenticated (Post-Legal)** | `/`, `/cases`, `/cases/new`, `/cases/:id`, `/documents/upload`, `/documents/:id`, `/search`, `/shared`, `/approvals`, `/audit`, `/reports`, `/retention`, `/admin/users`, `/profile` | Protected by `RequireAuth` + `RequireLegalAccepted` |
| **Dev-Only (`import.meta.env.DEV`)** | `/dev/components`, `/dev/layouts` | Excluded in production builds (`import.meta.env.DEV` is false) |

### 2.2 Backend REST Endpoints (`backend/src/main/java/.../web/`)

All 56 mapped REST endpoints match `docs/API_CONTRACT.md` (0 undocumented REST endpoints found):

| Area | Controller | Endpoints |
|---|---|---|
| **Auth** | `AuthController` (`/api/auth`) | `POST /login` (public), `GET /me`, `POST /forgot-password` (public), `POST /reset-password` (public) |
| **Legal** | `LegalController` (`/api/legal`) | `GET /status`, `POST /accept` |
| **Profile** | `ProfileController` (`/api/users/me`) | `PUT /`, `PUT /password`, `PUT /signing-key` |
| **Users & Departments** | `UserController` (`/api/users`), `DepartmentController` (`/api/departments`) | `GET /users`, `GET /users/lookup`, `POST /users/invite`, `PATCH /users/{id}`, `GET /departments`, `POST /departments` |
| **Cases** | `CaseController` (`/api/cases`) | `GET /`, `POST /`, `GET /{id}`, `PATCH /{id}`, `GET /{id}/members`, `PUT /{id}/members/{userId}`, `DELETE /{id}/members/{userId}`, `GET /{id}/documents` |
| **Documents** | `DocumentController` (`/api/documents`), `CommentController` (`/api/documents/{id}/comments`) | `POST /`, `POST /{id}/versions`, `GET /{id}`, `PATCH /{id}`, `GET /{id}/versions`, `GET /{id}/chain-of-custody`, `GET /{id}/versions/{versionId}/download`, `POST /{id}/versions/{versionId}/verify`, `POST /{id}/versions/{versionId}/signature`, `GET/POST /{id}/comments` |
| **Shares** | `ShareController` (`/api`) | `POST /documents/{id}/shares`, `GET /documents/{id}/shares`, `DELETE /documents/{id}/shares/{shareId}`, `GET /shares/with-me` |
| **Approvals** | `ApprovalController` (`/api`) | `POST /documents/{id}/approvals`, `GET /approvals/pending`, `POST /approvals/{id}/approve`, `POST /approvals/{id}/reject` |
| **Legal Hold & Retention** | `LegalHoldController` (`/api`), `RetentionPolicyController` (`/api`) | `POST /documents/{id}/legal-hold`, `DELETE /documents/{id}/legal-hold`, `GET /legal-holds`, `GET/POST /retention-policies`, `PUT /retention-policies/{id}`, `PUT /documents/{id}/retention-policy` |
| **Search, Audit, Reports** | `SearchController`, `AuditController`, `ReportController` | `GET /api/search`, `GET /api/audit`, `GET /api/audit/verify`, `GET /api/reports/audit.csv` |
| **Notifications & Dashboard** | `NotificationController`, `DashboardController` | `GET /api/notifications`, `POST /api/notifications/{id}/read`, `POST /api/notifications/read-all`, `GET /api/dashboard` |

### 2.3 Actuator & OpenAPI Endpoints

- **Actuator** (`application.properties`, `application-prod.properties`, `SecurityConfig.java`):
  - Exposed: `health`, `info`, `prometheus`.
  - `/actuator/health` and `/actuator/health/**` (liveness/readiness) are `permitAll()`.
  - `/actuator/**` (including `/actuator/info`, `/actuator/prometheus`) requires `ROLE_ADMIN`.
- **Swagger / OpenAPI** (`OpenApiConfig.java`, `application-prod.properties`):
  - `app.swagger.enabled=true` in default/dev, `false` in `prod`.
  - `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**` require `ROLE_ADMIN`.

### 2.4 File Upload & Download Paths

- **Upload:** `POST /api/documents` and `POST /api/documents/{id}/versions` (`multipart/form-data`, max 50MB file / 55MB request). Staged in `/tmp`, encrypted with AES-256-GCM (IVE1 format) via `FileEncryptionService`, uploaded to Supabase Storage `POST /storage/v1/object/{bucket}/{objectName}`.
- **Download / Verify:** `GET /api/documents/{id}/versions/{versionId}/download` and `POST /api/documents/{id}/versions/{versionId}/verify`. Streams encrypted object from Supabase Storage `GET /storage/v1/object/authenticated/{bucket}/{objectName}`, decrypts with `FileEncryptionService`, and streams plaintext (or verifies SHA-256).

### 2.5 Outbound Calls

- **Supabase Postgres:** JDBC (`DB_URL`, `sslmode=require`), HikariCP pool (max 20).
- **Supabase Storage REST API:** `SupabaseStorageService` (`RestClient` using `SUPABASE_URL`, `SUPABASE_SECRET_KEY`, `SUPABASE_BUCKET`).
- **SMTP:** `EmailService` via `JavaMailSender` (`SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `starttls.required=true`, `app.mail.log-only=false` in `prod`).

### 2.6 Infrastructure Surfaces (`deploy/`)

- **Docker:** `backend.Dockerfile` (`eclipse-temurin:27-jre-alpine`, non-root `appuser`, port 8080, `/tmp` volume), `frontend.Dockerfile` (`nginxinc/nginx-unprivileged:1.25-alpine`, port 8080).
- **Kubernetes (`deploy/k8s/`):** `webapps` namespace, `infoveri-backend` (2 replicas, `readOnlyRootFilesystem: true`, `runAsNonRoot: true`), `infoveri-frontend` (2 replicas), `infoveri-config` ConfigMap, `infoveri-secrets` Secret, AWS ALB `Ingress` (`alb.ingress.kubernetes.io/ssl-redirect: "443"`, `ELBSecurityPolicy-TLS13-1-2-2021-06`). `optional/network-policies.yaml` is not enabled by default.
- **Jenkins (`deploy/jenkins/Jenkinsfile.backend`):** Builds/tests backend, runs Trivy, pushes to Docker Hub (`dockerhub-credentials`), updates Kustomize overlay and deploys to EKS (`EKS-1`), sends Slack notifications (`slack-token`).

### 2.7 Environment Variables

| Variable | Secret? | Used By |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | No | Backend (`dev` / `prod`) |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Yes (`DB_PASSWORD`, connection string) | Backend Postgres |
| `SUPABASE_URL`, `SUPABASE_BUCKET` | No | Backend Storage |
| `SUPABASE_SECRET_KEY` | Yes | Backend Storage (`service_role`) |
| `JWT_SECRET` | Yes | Backend JWT HS256 signing |
| `FILE_ENCRYPTION_ACTIVE_KEY_ID`, `FILE_ENCRYPTION_KEY_<ID>` | Yes (`FILE_ENCRYPTION_KEY_*`) | Backend AES-256-GCM envelope encryption |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD` | Yes (`ADMIN_PASSWORD`) | Backend first-run bootstrap |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `MAIL_FROM` | Yes (`SMTP_USERNAME`, `SMTP_PASSWORD`) | Backend email |
| `APP_FRONTEND_URL`, `APP_CORS_ALLOWED_ORIGINS` | No | Backend links & CORS |
| `APP_LEGAL_TERMS_VERSION`, `APP_LEGAL_PRIVACY_VERSION` | No | Backend legal gate |
| `VITE_API_BASE_URL` | No | Frontend build-time API base (`/api` in prod) |

---

## 3. Threat Model

### 3.1 Threat Actors & Objectives

| Threat Actor | Capabilities | Primary Objectives |
|---|---|---|
| **External Outsider** | Unauthenticated internet access to ALB (`/` and `/api`) | Exploit unauthenticated endpoints, brute-force logins, enumerate accounts, inject XSS/SQLi, access exposed files/Actuator/Swagger |
| **Logged-in User (Wrong Role)** | Valid JWT for a non-admin/non-auditor role (e.g., `VIEWER`, `OFFICER`, `CLERK`) | Escalate privileges to `ADMIN`/`AUDITOR`, access `/api/users`, `/api/audit`, `/api/reports`, `/api/retention-policies`, or bypass `LEGAL_ACCEPTANCE_REQUIRED` |
| **User of Another Case** | Valid JWT, member of Case A only | Read, modify, share, or download Case B documents via IDOR (UUID guessing), search snippets, dashboard/notifications, or expired/revoked shares |
| **Malicious Insider** | Authorized case member or `ADMIN` | Exfiltrate `SECRET` documents without clearance, tamper with `audit_log` or `document_versions` to cover tracks, abuse legal holds |
| **Stolen Token Holder** | Possesses a victim's valid JWT (via XSS, device compromise, or network leak) | Replay JWT to access/download sensitive records until token expiration (`60` min default) |
| **Storage / Backup Attacker** | Read access to Supabase Storage bucket `documents`, DB backups, or container images | Decrypt stored evidence blobs, extract PII/secrets from backups, logs, or image layers |

### 3.2 Key Exposure Areas to Verify in Phases 1–7

1. **Authentication & Session:** Brute-force/lockout, password reset token handling, JWT algorithm pinning & role freshness, `sessionStorage` XSS exposure.
2. **Authorization & IDOR:** Consistent `AccessPolicy` enforcement across all 56 endpoints, clearance checks for `SECRET` documents, share expiry/revocation, legal gate bypasses.
3. **File Handling & Cryptography:** Tika MIME validation, zip-bomb/XXE in text extraction, IVE1 AES-256-GCM nonce/AAD/key handling.
4. **Infrastructure & Headers:** Nginx CSP (`unsafe-inline` currently present), `X-Robots-Tag`, rate-limiting behind ALB (`X-Forwarded-For`), Kubernetes `NetworkPolicy` (currently disabled), `postgres` DB role privilege level.
