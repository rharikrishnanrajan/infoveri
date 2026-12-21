# Security Policy & Contributor Guidelines

## Reporting a Vulnerability

If you discover a security vulnerability in Infoveri, **do not** open a public issue or paste secrets, tokens, or case data into chat/tickets. Report it privately to the security maintainer with:
- Affected component and file/endpoint
- Steps to reproduce or proof-of-concept (using dummy data only)
- Potential impact

---

## Secure Development Rules

1. **Secrets:** Never commit `.env`, keys, certificates, or Kubernetes `secret.yaml` files. All secrets come from environment variables (`StartupSecretValidator` enforces this in `prod`).
2. **Authorization & IDOR:** Every endpoint must be authenticated (except `/api/auth/login`, `/api/auth/forgot-password`, `/api/auth/reset-password`, `/actuator/health`) and enforce case/document access via `AccessPolicy`. Admin/Auditor endpoints must be gated in both `SecurityConfig` and `@PreAuthorize`.
3. **DTOs Only:** Controllers must bind dedicated `record` DTOs with Jakarta Validation (`@Valid`), never JPA entities.
4. **Database & Storage:** Use bound SQL parameters only. Never return storage paths or raw storage keys to clients. Never modify or delete `audit_log` rows.
5. **File Encryption (IVE1):** Never log, return, or reuse DEKs or nonces. Always bind `storagePath` and chunk metadata in GCM AAD.
6. **Frontend XSS & CSP:** Never use `dangerouslySetInnerHTML`, `innerHTML`, `eval`, or `localStorage` for tokens. Keep `script-src 'self'` without `'unsafe-inline'`.

---

## Key Rotation Procedure

### JWT Signing Secret (`JWT_SECRET`)
1. Generate a new ≥32-byte base64 secret: `openssl rand -base64 32`.
2. Update `.env` / Kubernetes `Secret` (`infoveri-secrets`) and restart backend pods.
3. All active user sessions are immediately signed out and must re-authenticate.

### File Encryption Keys (`FILE_ENCRYPTION_KEY_<ID>`)
1. Generate a new 32-byte base64 key: `openssl rand -base64 32`.
2. Add it under a new key ID (e.g., `FILE_ENCRYPTION_KEY_K2`) in `infoveri-secrets`.
3. Update `FILE_ENCRYPTION_ACTIVE_KEY_ID=k2` in `infoveri-config` / `.env` and restart backend pods.
4. **CRITICAL:** Never delete `FILE_ENCRYPTION_KEY_K1` or any older key ID that still protects existing files in Supabase Storage.

### Database & Supabase Keys
- Rotate `DB_PASSWORD` and `SUPABASE_SECRET_KEY` in the Supabase Dashboard, update `infoveri-secrets` via `deploy/scripts/create-secrets.ps1` (or `.sh`), and restart backend pods.
