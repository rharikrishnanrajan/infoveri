# Infoveri

**Infoveri** is a security-first Document Management System (DMS) for legal and investigation records—supporting cases, versioned evidence, chain-of-custody tracking, approvals, legal holds, retention policies, and a tamper-evident audit log.

---

## Architecture

```
Browser (React 19 + Vite SPA)
   │  HTTPS / Bearer JWT (in-memory + sessionStorage)
   ▼
AWS ALB / Nginx Reverse Proxy
   ├── "/"    ──► Frontend Pod (nginx-unprivileged:1.25-alpine, port 8080)
   └── "/api" ──► Backend Pod  (Spring Boot 4.2.0 / JDK 27, port 8080)
                     ├──► Supabase Postgres (Session Pooler, SSL, RLS enabled)
                     ├──► Supabase Storage  (Private bucket `documents`, AES-256-GCM IVE1 blobs)
                     └──► SMTP Server       (STARTTLS transactional emails)
```

### Core Security & Design Principles
- **Zero-Trust Frontend:** The React SPA communicates exclusively with `/api` and never connects to Supabase directly. Strict CSP (`script-src 'self'`), `noindex`/`nofollow`, `robots.txt` (`Disallow: /`), and no third-party trackers or cookies.
- **Stateless Auth & RBAC:** Short-lived HS256 JWTs (`60` min default) validated against live database user status/roles on every request, enforced alongside `LegalGateFilter` (`LEGAL_ACCEPTANCE_REQUIRED`), `@PreAuthorize` role gates, and per-case/document `AccessPolicy` across 6 roles (`ADMIN`, `INVESTIGATING_OFFICER`, `PROSECUTOR`, `COURT_CLERK`, `FORENSIC_ANALYST`, `AUDITOR`).
- **Envelope File Encryption (IVE1):** Uploaded files are validated by content (Apache Tika) and encrypted chunk-by-chunk with AES-256-GCM using per-file 256-bit DEKs wrapped by environment-managed KEKs (`FILE_ENCRYPTION_KEY_<ID>`) before reaching Supabase Storage.
- **Tamper-Evident Audit Trail:** Append-only hash-chained `audit_log` verified via `public.verify_audit_chain()`.

---

## Repository Structure

```
D:\Infoveri\
├── backend\                 Spring Boot 4.2.0 API (Maven wrapper, com.legaldms.dmsbackend)
├── frontend\                React 19 + Vite + Tailwind CSS v4 SPA
├── deploy\
│   ├── docker\              Multi-stage Dockerfiles & hardened nginx.conf
│   ├── jenkins\             Jenkinsfile.backend (build, test, SonarQube, Trivy, Semgrep, ZAP, EKS)
│   ├── k8s\                 Kustomize base, prod overlay (ALB Ingress), optional NetworkPolicies
│   └── scripts\             dev.ps1, build-all.ps1, create-secrets.ps1/.sh, deploy-frontend.sh
├── docs\                    API_CONTRACT.md, DESIGN.md, THREAT_MODEL.md, SECURITY_REPORT.md, SECURITY.md
├── legal\                   TERMS_AND_CONDITIONS.md, PRIVACY_POLICY.md (synced into frontend/public/legal)
├── sql\                     Storage bucket & least-privilege DB role (infoveri_app) SQL scripts
├── tests\                   Root Playwright E2E tests
├── docker-compose.yml       Local full-stack container setup (backend:8080, frontend:5173)
└── .env.example             Environment variable template (copy to .env; never commit .env)
```

---

## Prerequisites

- **JDK 27** (backend build/runtime; `backend.Dockerfile` uses `eclipse-temurin:27-jdk-alpine` / `27-jre-alpine`)
- **Node.js 24 LTS** & **npm** (frontend build/tests)
- **Docker** (with BuildKit: `DOCKER_BUILDKIT=1`) for containerized runs
- **kubectl** + **kustomize** + **AWS CLI** for EKS deployments
- **Supabase** project (Postgres session pooler + private `documents` Storage bucket)

---

## Local Development

### 1. Configure Environment Variables

Copy `.env.example` to `.env` at the repository root and fill in your Supabase, JWT, and encryption values:

```powershell
Copy-Item .env.example .env
```

Key variables (see [`.env.example`](.env.example) for full details):
- **Database:** `DB_URL` (`jdbc:postgresql://...?sslmode=require`), `DB_USERNAME`, `DB_PASSWORD`
- **Supabase Storage:** `SUPABASE_URL`, `SUPABASE_SECRET_KEY` (server-side `service_role` key), `SUPABASE_BUCKET=documents`
- **Security:** `JWT_SECRET` (base64, ≥32 bytes), `FILE_ENCRYPTION_ACTIVE_KEY_ID=k1`, `FILE_ENCRYPTION_KEY_K1` (base64, 32 bytes)
- **App / CORS / Legal:** `APP_FRONTEND_URL`, `APP_CORS_ALLOWED_ORIGINS`, `APP_LEGAL_TERMS_VERSION`, `APP_LEGAL_PRIVACY_VERSION`
- **Frontend (`frontend/.env.local`):** `VITE_API_BASE_URL=http://localhost:8080/api` (defaults to `/api` in production)

### 2. Run Backend & Frontend Locally

**Backend** (`http://localhost:8080`, health at `/actuator/health`):
```powershell
cd backend
$env:SPRING_PROFILES_ACTIVE = "dev"
.\mvnw spring-boot:run
```

**Frontend** (`http://localhost:5173`):
```powershell
cd frontend
npm install
npm run dev
```

*(Or run both together with `.\deploy\scripts\dev.ps1`.)*

### 3. Run with Docker Compose

```powershell
docker compose up --build
```
- **Backend:** `http://localhost:8080`
- **Frontend (Nginx):** `http://localhost:5173` (health: `/healthz`)

---

## Testing & Quality Checks

### Backend
```powershell
cd backend
.\mvnw -B verify
```
Runs unit tests, IVE1 encryption tests, `AccessPolicy` tests, `StartupSecretValidatorTest`, `BackendSecurityIntegrationTest`, and packages the production JAR.

### Frontend
```powershell
cd frontend
npm test        # Vitest unit & integration suite
npm run lint    # oxlint
npm audit       # dependency vulnerability check
npm run build   # production bundle (no source maps)
```

---

## Deployment (AWS EKS)

1. Provision Kubernetes secrets from `.env` (never committed, never passed through Jenkins):
   ```powershell
   .\deploy\scripts\create-secrets.ps1
   ```
   *(Or `./deploy/scripts/create-secrets.sh` on Linux/macOS.)*
2. Update placeholders in `deploy/k8s/base/configmap.yaml`, `deploy/k8s/overlays/prod/ingress.yaml`, and `deploy/k8s/overlays/prod/kustomization.yaml`.
3. **Backend:** Trigger `deploy/jenkins/Jenkinsfile.backend` (builds, tests, runs SonarQube + Trivy + optional Semgrep/ZAP, pushes immutable image tag, deploys to EKS).
4. **Frontend:** Run `./deploy/scripts/deploy-frontend.sh` with an immutable `TAG`.

---

## Documentation & Security

- **API Contract:** [docs/API_CONTRACT.md](docs/API_CONTRACT.md)
- **Design System:** [docs/DESIGN.md](docs/DESIGN.md)
- **Threat Model:** [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md)
- **Security Audit Report & Pre-Launch Checklist:** [docs/SECURITY_REPORT.md](docs/SECURITY_REPORT.md)
- **Contributor Security Guide & Key Rotation:** [docs/SECURITY.md](docs/SECURITY.md)
- **Least-Privilege DB Role SQL:** [sql/least_privilege_role.sql](sql/least_privilege_role.sql)
