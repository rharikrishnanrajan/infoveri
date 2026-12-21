# Prompt: Security audit, hardening and pre-launch checks for Infoveri

Paste everything below into your AI coding tool (Claude Code, Cursor, Copilot Chat or similar) with **`D:\Infoveri`** open as the workspace. Run it **after** the backend, frontend and deployment prompts have produced working code. Read first: `docs/API_CONTRACT.md`, `docs/DESIGN.md`, `legal/`, and the other prompts in `prompts/`.

---

## Role and goal

You are a senior application security engineer. **Audit the whole Infoveri project and fix what you find**, then prove the fixes with tests and tool output. Infoveri is a secure document management system for legal and investigation records, so its data (victims, witnesses, suspects, evidence) is extremely sensitive. A mistake here has real consequences.

Be honest about limits: nobody can promise "no vulnerabilities". Your job is to **find real problems, fix them correctly, verify each fix, and clearly list what is still risky or needs a human decision.** Never claim something is secure without evidence from a test, a scan, or a code reference.

## The system you are securing

- **Frontend:** React (Vite) single-page app in `D:\Infoveri\frontend`, JWT kept in memory and `sessionStorage`, talks only to the backend. Served by Nginx.
- **Backend:** Spring Boot 4.2.1 on JDK 27 in `D:\Infoveri\backend`, REST API under `/api`, stateless JWT in the `Authorization` header, BCrypt passwords, role-based and per-case access (`AccessPolicy`), append-only hash-chained audit log, **application-layer file encryption** (AES-256-GCM, keys from environment variables).
- **Data:** Supabase Postgres (the backend connects through the pooler; row-level security is on for every table with no policies; the audit and version-protection triggers exist) and a **private** Supabase Storage bucket `documents` that holds only encrypted files. Supabase project ID `ntdsuvyoescwyzscdbpz`.
- **Hosting:** Docker images, Kubernetes manifests (Kustomize) and a Jenkins pipeline, all in `D:\Infoveri\deploy`; target AWS EKS behind an ALB ingress.
- **Secrets:** real values live only in `D:\Infoveri\.env` (git-ignored). **Never open, print, copy, log or commit it.** If you must check which names exist, read only `.env.example`.

## Scope decisions (read before you add features)

This is a **private, authenticated application, not a public marketing site.** Some popular "pre-launch" items would make Infoveri **less** safe or are wrong for it. Follow this table and do not add the "do not add" items unless I ask.

| Item | Decision |
|---|---|
| Hide API keys, secrets off the front end, check env variables, check Git for secrets | **Do (Phase 1).** |
| Force HTTPS, HSTS, security headers, CORS, rate limiting, CSP | **Do.** |
| Privacy policy and Terms pages | **Already specified; verify** they exist, are reachable when logged out, and the accept flow works. |
| Cookie consent banner | **Do not add.** The app sets no cookies (session token is in `sessionStorage`). Only add a banner if a cookie or analytics tool is ever added. Verify that no cookie is set. |
| Google Analytics, UTM tracking, any third-party tracker, chat widgets, WhatsApp or floating contact button | **Do not add.** Third-party scripts would leak usage data and risk code injection on a system holding legal records. Verify none exist. |
| Social preview image, Open Graph tags, sitemap, SEO descriptions | **Do not add.** Instead make the whole app **non-indexable**: `robots.txt` with `Disallow: /`, `<meta name="robots" content="noindex, nofollow">`, and `X-Robots-Tag: noindex, nofollow`. Page titles must be generic and never include case data. |
| Favicon, custom 404 page, form validation, error and success messages, mobile layout, contrast, skip-to-content link, password visibility toggle, confirmation dialogs for destructive actions | **Verify and fix gaps** (they are in the frontend specs). |
| Dark mode toggle | Not needed (the design is dark only). |
| Caching | **Never cache sensitive responses.** API and download responses: `Cache-Control: no-store`. Only hashed static assets get long caching. |
| Load balancing, reverse proxy, CI/CD, Docker, Kubernetes, service discovery | Already provided by the ALB ingress, Nginx, Jenkins, Docker, Kubernetes DNS. **Review their security**, do not rebuild them. |
| API gateway, circuit breaker | Not needed now. Add sensible **timeouts and limited retries** for calls to Supabase and SMTP. Mention AWS WAF (managed rules and a rate-based rule on the ALB) as an optional extra layer. |
| Prompt injection | Not applicable: the app has no AI features. If any are added later, treat all model input and output as untrusted. |
| Payment page, unverified webhooks | Not applicable: there are none. Confirm that no webhook endpoint exists. |
| "Give it to an open-source model if Claude doesn't do it" | Not needed. Use proven **open-source security tools** (Phase 8) and a human review. An AI model can miss things; tools and tests give evidence. |

## Working rules

- **Work in phases. After each phase, stop and give me a short report**: what you checked, what you found (with severity: Critical, High, Medium, Low), what you fixed, how you verified it, and what needs my decision. Wait for me to say "continue".
- **Evidence over claims.** For every finding give the file and line, and for every fix give the test or command output that proves it.
- Make **small, reviewable changes**, one concern per commit message suggestion. Do not change application behavior beyond what a security fix needs. If a fix would break the API contract or a user flow, **stop and ask**.
- **Never open, print, log or commit secrets** (`.env`, keys, tokens, passwords). If you find a secret in a tracked file or in Git history, report **only the file, commit id and kind of secret, never its value**, tell me to rotate it, and do **not** rewrite Git history without my approval.
- **Do not change the production database yourself.** For any database or Supabase change, write the SQL to `sql/` (or the exact dashboard steps) with an explanation and a rollback, and let me run it.
- Do not disable a security control to make a test pass. Do not weaken CSP, CORS or authentication "temporarily".
- If you are unsure, say so and ask. Do not guess.

## Phase 0: Inventory and threat model (no changes)

List every entry point: all routes in the frontend, all endpoints in the backend (compare with `docs/API_CONTRACT.md`, flag any undocumented endpoint), actuator and Swagger endpoints, file upload and download paths, outbound calls (Supabase, SMTP), the Docker, Kubernetes and Jenkins surfaces, and every environment variable. Write a short threat model: who the attackers are (outsider, a logged-in user of the wrong role, a user of another case, a malicious insider, a stolen token, someone with access to storage or backups), what they want, and where the system is exposed. Save it as `docs/THREAT_MODEL.md`.

## Phase 1: Secrets, keys and Git

1. Scan the **working tree and the full Git history** for secrets with `gitleaks` (and `trufflehog` if available). Check `.env.example` contains **names only**.
2. Check `.gitignore` and `.dockerignore` files keep `.env*`, keys and Kubernetes secrets out of Git and images. Check that no image layer, build argument or Kubernetes ConfigMap contains a secret.
3. **Front end:** build the frontend and search `dist/` (including source maps) for keys, tokens, `sb_secret_`, `sb_publishable_`, JWT secrets, passwords, internal URLs and file paths. Only `VITE_API_BASE_URL` may appear. Turn **source maps off** in production builds. The Supabase client library must not be present.
4. **Backend:** confirm that every secret comes from an environment variable, that startup in the `prod` profile fails if a required secret is missing or weak (JWT secret under 32 bytes, encryption key not 32 bytes), that nothing secret is logged (check logging statements and request logging), and that error responses never contain secrets, SQL or stack traces.
5. Report secrets that must be **rotated** (anything ever committed or pasted into a chat, including the Supabase publishable key and any password or key shared in conversations). Give the rotation steps for: database password, Supabase secret key, JWT secret (note this signs everyone out), and the file encryption keys (explain that rotating adds a new key id and keeps the old key so old files stay readable; **never delete an old key that still protects files**).

## Phase 2: Backend security

**Authentication**
- Passwords: BCrypt with a sensible strength, minimum length and a check against very common passwords; never log or return hashes. Constant-time comparison; same error and similar timing for unknown user and wrong password (no account enumeration). Lockout after repeated failures, as specified.
- JWT: signature algorithm pinned (reject `none` and algorithm confusion), `exp` required and short (60 minutes by default), secret strength checked, role taken from the database on each request or checked against it for sensitive actions, not trusted blindly from the token. Document the known limit that a stolen token stays valid until it expires and what could reduce it (shorter expiry, a server-side revocation list).
- Password reset: random token, only the hash stored, 30-minute expiry, single use, no reveal of whether an email exists, rate limited.
- **Admin protection:** only ADMIN can change roles or statuses; nobody can promote themselves; the last active ADMIN cannot be disabled or demoted; sensitive admin actions are audited. Recommend and, **if I agree**, design two-step verification (TOTP) for ADMIN accounts (the `two_factor_enabled` column exists but the API contract has no endpoints for it; propose the contract change first).

**Authorization (the most important part)**
- **Every endpoint requires authentication** except `/auth/login`, `/auth/forgot-password`, `/auth/reset-password`, and `/actuator/health`. Prove it with an automated test that calls every mapped endpoint without a token and expects 401.
- **Role and case access (IDOR and privilege escalation):** write an automated test matrix: each of the six roles against each endpoint, plus "user not in the case", "VIEW-only member", "expired share", "revoked share", "SECRET document without clearance". Test that IDs belonging to other cases cannot be read or changed by guessing UUIDs. Test that listing, search, dashboard, notifications, audit and reports never leak data the caller may not see.
- **Hidden admin routes are not security.** Admin screens are hidden in the UI by role, but every admin endpoint must enforce `ADMIN` on the server (`@PreAuthorize` or equivalent). Optionally restrict admin APIs further (for example, require a recent login or MFA). Check path-matching bypasses: trailing slashes, double encoding, `..`, case differences, HTTP method override, and `/api/...` versus actuator and Swagger paths.
- **Mass assignment:** controllers accept DTOs only; no entity is bound from request bodies; clients cannot set `role`, `status`, `created_by`, `id`, `approval_status`, `sha256` or storage paths.
- Legal gate: the `LEGAL_ACCEPTANCE_REQUIRED` check cannot be bypassed.

**Input and injection**
- No string-built SQL anywhere. All native queries (including full-text search) use bound parameters. Validate and bound every request DTO (lengths, formats, enum values, page size maximum 100).
- **File upload:** type checked on the real content (Tika), size limit enforced before and during reading, safe handling of file names (they are stored in the database only, never in storage paths), protection against zip bombs and XML external entity attacks in parsers used for text extraction (limit size, depth and time; disable external entities), and no execution or rendering of uploaded content on the server.
- **SSRF:** confirm the backend never fetches a URL taken from user input. **No deserialization** of untrusted data, no `eval` or scripting.
- Output encoding: JSON only; set correct `Content-Type` and `X-Content-Type-Options: nosniff` everywhere. Downloads use `Content-Disposition: attachment`.

**Protection and exposure**
- **Rate limiting** on login, forgot-password, reset-password and other sensitive endpoints (per IP and per account), with 429 and `Retry-After`, and a sensible global limit. Test it. Note that behind the ALB the real client IP comes from `X-Forwarded-For`: configure the forwarded-header handling safely so the limiter cannot be spoofed.
- **CORS:** only the exact frontend origin(s) from `APP_CORS_ALLOWED_ORIGINS`, specific methods and headers, no wildcard, no credentials unless needed. Test with a foreign origin.
- **CSRF:** the API uses a bearer token in a header and no auth cookies, so CSRF protection is not needed; verify that **no cookie-based authentication exists** and say so in the report.
- **Security headers** on every API response: `Cache-Control: no-store` for API and downloads, `X-Content-Type-Options: nosniff`, `Strict-Transport-Security` (when behind HTTPS), `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`.
- **Debug off:** no DevTools in the production artifact (verify the jar), no `debug=true`, error responses with no stack traces or internal messages (`server.error.include-*` set to never), Swagger UI disabled or admin-only in `prod`, `/v3/api-docs` protected, **Actuator** exposes only `health` (and `prometheus` only inside the cluster or behind authentication), H2 console and any test endpoints absent.
- Logging: no passwords, tokens, keys, file contents or full personal data in logs; audit log entries hold ids and hashes only.
- **Encryption module review:** read the implementation against the "IVE1" format in `prompts/01_BACKEND_PROMPT.md`. Check: random nonces never reused, AAD binding, the key never logged or returned, constant-time-safe failures, tests for tampering, truncation, wrong path and wrong key. Flag any deviation as High.
- **Audit log:** confirm there is no code path that can update or delete audit rows, and that `verify_audit_chain()` reports valid.

**Database access**
- The backend currently connects as the powerful `postgres` role. Recommend and write (in `sql/`, **not run**) a **least-privilege role** (for example `infoveri_app`): only the table and function privileges the app needs, no ability to alter schema, and no UPDATE or DELETE on `audit_log` and `document_versions` content. Explain how to switch the connection and test it, and a rollback.
- In the Supabase dashboard (give me the steps, do not assume access): remove `public` from the **exposed schemas** of the Data API since the backend does not use it, keep every table's row-level security on, confirm the `documents` bucket is private with no storage policies, enforce SSL, turn on MFA for all dashboard accounts, restrict database network access if the plan allows, and enable and test **backups** (note point-in-time recovery is a paid feature; also back up the file encryption keys offline).

## Phase 3: Frontend security

- **XSS:** search for `dangerouslySetInnerHTML`, `innerHTML`, `eval`, `new Function`, `document.write`, `javascript:` URLs and unsafe `href`/`src` built from data. The only allowed raw HTML is the search snippet, which must be sanitized with a strict allow-list (only the highlight tag). Markdown for the legal pages is sanitized, with no raw HTML. All user data is rendered as text. Test with payloads such as `<img src=x onerror=alert(1)>` in titles, tags, comments, case names and file names.
- **Token handling:** the JWT is only in memory and `sessionStorage` (never `localStorage`), cleared on logout and on 401. Acknowledge the trade-off: a `sessionStorage` token can be stolen by XSS, so **the Content-Security-Policy and XSS rules above are what protect it.**
- **CSP in Nginx** (also deliver it as a meta fallback only if needed): `default-src 'self'`, `script-src 'self'` (no `unsafe-inline`, no `unsafe-eval`), `style-src 'self'` (justify any exception), `img-src 'self' data: blob:`, `connect-src 'self'`, `font-src 'self'`, `frame-ancestors 'none'`, `base-uri 'self'`, `form-action 'self'`, `object-src 'none'`. Test that the built app works under it. Add `Permissions-Policy`, `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff`.
- **Routes and the open-redirect risk:** after login, the "return path" must be an internal path only. Remove the `/dev/components` page and the MSW mocks from production builds. Unauthorized users must never see protected data flash on screen.
- **Hidden admin routes:** hide admin navigation by role, but treat the UI as untrusted; the server is the control. Do not leak a list of admin endpoints beyond what the route table needs.
- Forms: client-side validation for usability, **never as the only validation**; no sensitive data in URLs, query strings or the browser history; password fields use `autocomplete` correctly; no sensitive data in `console.log`; downloads use blob URLs that are revoked after use.
- No third-party scripts, fonts or CDNs at runtime. No analytics, no trackers, no cookies. Verify with the browser's network tab and a build search.
- Page titles are generic; set `noindex` as in the scope table; add `robots.txt`.

## Phase 4: Deployment, containers and infrastructure

- **HTTPS everywhere:** the ALB redirects HTTP to HTTPS with a valid ACM certificate, modern TLS policy, **HSTS** (start with a short max-age, then raise it), no mixed content.
- **Nginx:** security headers from Phase 3, no directory listing, no server version, only the needed methods, `/healthz` only.
- **Exposed files check:** request `/.env`, `/.git/config`, `/actuator/env`, `/actuator/heapdump`, `/swagger-ui.html`, `/v3/api-docs`, `/*.map`, `/backup.zip`, `/robots.txt` against the running images and the ingress, and report each result. None of the first seven may be reachable.
- **Dockerfiles:** run `hadolint`; non-root, pinned base images, no secrets, minimal packages, no build tools in the runtime image, read-only root filesystem.
- **Kubernetes:** run `kube-linter` or `kubesec` or `checkov`; security contexts, no privileged pods, resource limits, a NetworkPolicy that only allows what is needed, RBAC limited to the namespace, **Secrets** only from the secure creation script, and a note on enabling EKS secrets encryption with KMS. No `latest` tags.
- **Jenkins:** no secrets in the Jenkinsfile, scoped credentials, the Docker socket is not world-writable, Jenkins itself is behind HTTPS and not open to the whole internet, and the SonarQube and Prometheus ports are not public. **Check `deploy` scripts and docs against the old security-group settings that opened many ports to everyone.**
- **Email:** the `MAIL_FROM` domain has SPF, DKIM and DMARC records (give me the DNS records to add), and reset and invite emails contain no confidential data.
- **Backups and recovery:** document and test how to restore the database, and how the file encryption keys are stored and recovered.

## Phase 5: Dependencies and unused code

- Update dependencies to the latest **stable** versions that work with JDK 27, Spring Boot 4.2.1 and the current React setup. Run `npm audit` and `npm outdated`, `.\mvnw dependency-check:check` (OWASP Dependency-Check) or an equivalent, and `trivy fs` and `trivy image`. Fix High and Critical findings; justify anything you cannot fix.
- Remove what is not needed: unused npm and Maven dependencies (`depcheck` and `mvn dependency:analyze`), unused routes, endpoints, components, test controllers, sample data, dead code, commented-out secrets, and unused Docker packages.
- Pin versions (lockfiles committed) and keep a plan for regular updates (for example Renovate or Dependabot).

## Phase 6: Known holes checklist (test each and record the result)

For every item write one line: **Not applicable (why)**, **Protected (how, with the test or code reference)**, or **Finding (severity)**.

SQL injection · cross-site scripting · cross-site request forgery · server-side request forgery · misconfigured CORS · remote code execution (including parser and deserialization risks) · prompt injection · session hijacking and token theft · exposed API keys · unauthenticated endpoints · mass assignment · unverified webhooks · public storage buckets · missing input validation · missing file upload validation · excessive AI tool permissions (review what the coding tools are allowed to read and run; they must not have `.env` or production access) · privilege escalation · authentication bypass · insecure direct object references · account enumeration · brute force · clickjacking · open redirects · information disclosure in errors and headers · insecure caching of sensitive data · log injection and sensitive data in logs.

## Phase 7: Pre-launch quality items that apply to a private app

Verify and fix only what is relevant: working forms with clear validation, error and success messages; the custom 404 and 403 pages; no placeholder text, broken links or console errors; mobile layout without horizontal scroll at 390 px; contrast and keyboard access (skip-to-content link, visible focus); favicon and generic page title; the Terms and Privacy pages and the accept screen; confirmation dialogs before reject, revoke, release hold and other destructive or critical actions; the "last updated" line on the legal pages; the password visibility toggle; a printable view of the legal pages only (do **not** add print styles that make confidential case content easy to print). Check page speed and image sizes (compress assets) but never at the cost of a security header.

## Phase 8: Tests, tools and the final report

1. Add automated **security tests** to the existing test suites (backend and frontend) for everything marked as tested above, and make them part of `.\mvnw verify` and `npm test`.
2. Run these open-source tools and keep their output summaries: `gitleaks`, `semgrep` (rules for Java, JavaScript and React), `npm audit`, OWASP Dependency-Check, `trivy` (filesystem, image and config), `hadolint`, `kube-linter` or `checkov`, and an **OWASP ZAP baseline scan** against the running stack (frontend and API, with an authenticated scan if possible). Add ZAP and Semgrep as optional Jenkins stages (non-blocking at first).
3. Write **`docs/SECURITY_REPORT.md`**: a summary table of findings by severity with status (fixed, accepted risk, needs my decision), the evidence for each fix, the checklist results, the commands to repeat the checks, the secrets that must be rotated, and a **residual risk** section that says plainly what is not covered (for example a stolen valid token until expiry, a compromised administrator, the loss of encryption keys, and the non-LTS JDK). Also write `docs/SECURITY.md` for contributors: how to report a vulnerability, the secure development rules, and how to rotate keys.
4. End with a **launch checklist** of manual steps for me (rotating secrets, Supabase dashboard settings, MFA for accounts, DNS records for email, certificate, backups tested, WAF decision) and the exact commands to re-run the checks before every release.

## Done when

- Every endpoint rejects unauthenticated access, and the role and case access test matrix passes.
- No secret appears in the working tree, Git history, images, logs or the built frontend, and the secrets that must be rotated are listed.
- Security headers, CSP, HTTPS, CORS and rate limiting are in place and tested; debug features, Swagger and Actuator are not exposed in production; the exposed-files check passes.
- No High or Critical finding remains unaddressed (fixed, or explicitly accepted by me with a reason).
- `docs/THREAT_MODEL.md`, `docs/SECURITY_REPORT.md` and `docs/SECURITY.md` exist, and all tests and scans are repeatable by one documented command list.

---

## Appendix: independent second review

After the work is done, get a second opinion from a **different reviewer**: a security-minded colleague, a different AI model, or a paid penetration test. Give the reviewer this text. An AI reviewer can miss things, so treat it as an addition to the tool scans and tests, not a replacement.

```
You are a skeptical application security reviewer. Review the Infoveri project in D:\Infoveri
(React frontend, Spring Boot backend, Supabase, Docker, Kubernetes, Jenkins) using docs/THREAT_MODEL.md
and docs/SECURITY_REPORT.md as context, but do not trust them. Try to find: authentication and
authorization bypass, IDOR and privilege escalation across the six roles and case membership, injection,
XSS (including the search snippet and legal pages), unsafe file upload and parsing, weaknesses in the
file encryption module (nonce reuse, AAD, key handling, error behavior), JWT mistakes, CORS and header
mistakes, exposed files and endpoints, secrets in code, Git history, images or logs, container and
Kubernetes misconfiguration, and gaps in rate limiting. For each finding give severity, file and line,
a concrete exploit scenario, and a recommended fix. List separately what you could not verify.
Never print or copy secret values; report only where they are.
```
