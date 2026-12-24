# Prompt: Gmail SMTP, password reset emails and user invitations

Paste everything below into your AI coding tool (Claude Code, Cursor, Copilot Chat or similar) with **`D:\Infoveri`** open as the workspace. Work in `D:\Infoveri\backend` (and only small, listed changes in the frontend). Read first: `prompts/01_BACKEND_PROMPT.md` (sections 1, 6 and 8), `docs/API_CONTRACT.md` and `docs/DESIGN.md`.

---

## Goal

Make these two flows work end to end, by real email through **Gmail SMTP**:

1. **Forgot password:** a user enters their email on the login page, receives an email with a one-time link, opens it, sets a new password, and can sign in.
2. **Invitations:** an ADMIN invites a person (`POST /users/invite`). The person receives an email with a link, **sets their own password**, and their account becomes ACTIVE.

Both use the same mechanism: a random one-time token, a link to the frontend page `/reset-password?token=...`, and `POST /auth/reset-password` (see `docs/API_CONTRACT.md`). Nobody ever receives a password by email, and an admin never sets or sees another user's password.

## Current situation to check first (Step 0, no changes)

Report how password reset works today: which controller and service handle `forgot-password`, `reset-password` and `users/invite`; whether any code calls the **Supabase client** or Supabase Auth for email (it must not; Infoveri does not use Supabase Auth); whether the mail dependency and `JavaMailSender` configuration exist; what happens in the `dev` and `prod` profiles when SMTP settings are empty; and whether anything is currently logged that could contain a token or link. Tell me what is missing.

## Configuration (environment variables only)

Values live in **`D:\Infoveri\.env`**, which you **never open, print, log or commit**. To check a variable, test only "present and not empty", never its value. Add the names (empty) to `D:\Infoveri\.env.example` with a comment each.

| Variable | Gmail value / meaning |
|---|---|
| `SMTP_HOST` | `smtp.gmail.com` |
| `SMTP_PORT` | `587` (STARTTLS). Port 465 with implicit SSL is an alternative; support both through one setting |
| `SMTP_USERNAME` | the full Gmail address |
| `SMTP_PASSWORD` | a Google **app password** (16 characters, entered without spaces), never the normal account password |
| `MAIL_FROM` | the same Gmail address (Gmail rewrites a different sender). Optional display name, for example `Infoveri <address>` |
| `MAIL_REPLY_TO` | optional |
| `APP_FRONTEND_URL` | base URL used in links, for example `http://localhost:5173` in development; the real HTTPS address in production. No trailing slash. |
| `APP_MAIL_MODE` | `smtp` (send real email) or `log` (development only: print the link in the console instead of sending). |
| `APP_RESET_TOKEN_MINUTES` | default `30` |
| `APP_INVITE_TOKEN_HOURS` | default `72` |

Spring settings to apply: `spring.mail.host/port/username/password` from the variables above, `mail.smtp.auth=true`, `mail.smtp.starttls.enable=true`, `mail.smtp.starttls.required=true` (for port 587), connection, read and write **timeouts of about 10 seconds**, and `mail.debug=false`. In the `prod` profile, **fail startup** if `APP_MAIL_MODE=smtp` and any SMTP value or `MAIL_FROM` or `APP_FRONTEND_URL` is missing, or if `APP_FRONTEND_URL` is not HTTPS. The `log` mode must be **refused in `prod`**.

Hide the provider behind a small `MailService` interface (`sendPasswordReset`, `sendInvitation`) with a `SmtpMailService` and a `LogMailService`, so I can later switch to Amazon SES or a company mail server by changing only environment variables, with no code change.

## Token mechanism (use the existing `password_reset_tokens` table; do not change the schema)

Columns: `id`, `user_id`, `token_hash` (unique), `expires_at`, `used_at`, `created_at`.

- Create the token from **32 bytes of `SecureRandom`**, encoded base64url. **Store only its SHA-256 hash.** The raw token exists only in the email link.
- Reset links expire after `APP_RESET_TOKEN_MINUTES`; invitation links after `APP_INVITE_TOKEN_HOURS`. Both are **single use**. When a new token is issued for a user, mark the user's other unused tokens as used (expired in effect), so only the newest link works.
- `POST /auth/reset-password {token, newPassword}`: look up by hash, check it is unused and unexpired, validate the password (the project's password policy: minimum length, not a very common password, not equal to the email), store a **BCrypt** hash, set `used_at`, reset `failed_login_count` and any lock, and **if the user was INVITED set the status to ACTIVE**. Do not allow DISABLED users to reset or activate. Return the same generic error for a wrong, expired or used token. Do not log the token.
- Setting a password never signs the user in automatically; they go to the login page.

## Behavior and security rules

- **`POST /auth/forgot-password {email}`** always returns **204**, whether or not the account exists, and takes about the same time either way: do the lookup and the sending **asynchronously** after the response is decided. Only send to users with status ACTIVE (and re-send the invitation to users who are still INVITED, with a fresh token). Never reveal whether an email exists.
- **Rate limits** on forgot-password and reset-password: per IP and per email (for example 5 requests per hour per email and a stricter limit per IP), answered with 429 and `Retry-After` (for forgot-password, still return 204 for an over-limit email to avoid leaking, but do not send).
- **`POST /users/invite`** (ADMIN only): validate email format and uniqueness (409 if the email or badge ID already exists), create the user with status INVITED and `password_hash` null, create the token, send the invitation. If the email cannot be sent, **keep the user** and the audit entry, log the failure (without secrets), and tell the admin clearly that the email failed and that the invitation can be re-sent. **Propose** (do not add silently) a contract addition `POST /users/{id}/resend-invite`, and an `emailSent` field on the invite response. Wait for my decision before changing `docs/API_CONTRACT.md`.
- **Email header injection:** reject or strip CR and LF in every address, name and subject. Validate recipient addresses strictly.
- **HTML escaping:** escape the user's name and every dynamic value in the HTML version of the email.
- **Never log or return** tokens, links (except in `log` mode in development, clearly marked), passwords, SMTP settings or hashes.
- **Audit** (through the existing audit service): `USER_INVITED`, `PASSWORD_RESET_REQUESTED`, `PASSWORD_RESET_COMPLETED`, `INVITATION_ACCEPTED`, `PASSWORD_RESET_FAILED`, and `MAIL_SEND_FAILED`, with the user id and IP address, and no token or email body.
- Emails contain **no case, document or other confidential information**. Only the person's name, the app name, the link and expiry.
- Add a short **cooldown** (about 60 seconds) between emails to the same address.

## The emails

Write a plain-text and a simple HTML version of each, clean and consistent with Infoveri's dark purple and cyan look (HTML email must work without external images or fonts; use inline styles, a table layout, and a text link fallback). Include the app name "Infoveri" and a short footer "This is an automated message. Do not reply."

1. **Password reset.** Subject: `Reset your Infoveri password`. Body: a greeting by name, "We received a request to reset your password", a button and a plain link, the expiry time in minutes, "If you did not request this, you can ignore this email; your password will not change", and a reminder never to share the link.
2. **Invitation.** Subject: `You have been invited to Infoveri`. Body: a greeting, "[Admin name] invited you to join Infoveri as [role]", a button "Set your password" with a plain link, the expiry in hours, a line that the invitation is personal and should not be forwarded, and a note that the Terms and Privacy Policy must be accepted at first sign-in.

Use the correct date and time zone formatting for the expiry, or just "valid for X minutes/hours".

## Frontend (small changes only, in `D:\Infoveri\frontend\src\features\auth`)

- **Forgot password page:** after submit, always show the same message ("If an account exists for this email, we have sent a reset link. Check your inbox and spam folder."), a link back to sign in, and a disabled button with a short countdown to prevent repeat clicks.
- **`/reset-password?token=`:** reads the token from the URL **and removes it from the address bar** (`history.replaceState`) once read, shows two fields (new password and confirm) with a show/hide toggle and a strength hint, submits to `POST /auth/reset-password`, shows a clear friendly message for an invalid or expired link with a button to request a new one, and on success sends the user to the login page with a success message. The same page serves invitations; use the wording "Set your password" when the page is opened from an invitation link if the backend tells it so, otherwise neutral wording.
- No token is ever stored in browser storage or logged.

## Tests

- Use **GreenMail** (an in-memory SMTP server) or an equivalent mock to test: the reset email and the invitation email are sent with the right subject, recipient and a link containing a token; the link uses `APP_FRONTEND_URL`; the text and HTML parts exist and escape a malicious name like `<script>`; CR/LF injection in an address or name is rejected.
- Token tests: only the hash is stored; expiry; single use; older tokens invalidated by a newer one; reset sets the password hash and activates an INVITED user; a DISABLED user cannot activate; wrong, expired and used tokens give the same response.
- Behavior tests: `forgot-password` returns 204 and the same timing class for unknown, active and disabled emails; rate limiting returns 429 where specified; `users/invite` requires ADMIN, rejects duplicates with 409, and keeps the user if sending fails; audit entries are written and contain no token.
- A **manual test script** in `backend/README.md`: set the variables, start the backend, request a reset for my own address, receive the email, set a password, sign in; then invite a second address and repeat.

## Gmail facts to respect (verify against Google's current documentation)

- A Google account needs **2-step verification** turned on before it can create an **app password**. App passwords are shown once.
- Gmail sends as the authenticated address, has **daily sending limits** (a few hundred recipients per day for a personal account), and may mark mail from automated senders as spam. Gmail SMTP is fine for development, a demo or a small team. **For real use, move to your own domain with Amazon SES, Google Workspace or a transactional email service** (with SPF, DKIM and DMARC records). Describe this in the README; the `MailService` design must make the switch an environment-only change.

## Kubernetes and deployment (tell me, do not change on your own)

List which names must be added to the Kubernetes Secret allow-list (`SMTP_USERNAME`, `SMTP_PASSWORD`) and ConfigMap (`SMTP_HOST`, `SMTP_PORT`, `MAIL_FROM`, `APP_FRONTEND_URL`, `APP_MAIL_MODE=smtp`), and the outbound network rule for SMTP port 587. If `D:\Infoveri\deploy` already exists, propose the exact edits and wait for my approval.

## Order of work

1. **Step 0 report** (current state, missing pieces).
2. **Configuration and `MailService`** (`SmtpMailService`, `LogMailService`), startup validation, `.env.example` names.
3. **Token service, `forgot-password`, `reset-password`**, rate limiting, audit entries, with tests.
4. **Invitation flow** (`users/invite`), email templates, with tests. Present the contract proposals.
5. **Frontend changes** for the two pages.
6. **README and manual test**, then a final real test with my Gmail settings: I will put the values in `D:\Infoveri\.env` myself and run the manual test.

After each step, run `.\mvnw clean verify` (and `npm run lint`, `npm test`, `npm run build` for the frontend step), and stop with a short summary: what changed, what to test, what you assumed, and anything I must do by hand. Stop and ask me if something conflicts with the API contract, the schema or these rules.

## Rules

- No schema changes; no changes to `docs/API_CONTRACT.md` without my approval.
- Never open, print, log or commit `.env`, tokens, links in production, passwords or SMTP credentials.
- Do not use the Supabase client or Supabase Auth for email.
- Keep everything else in the application as it is.

## Done when

- With `APP_MAIL_MODE=smtp` and my Gmail settings, a reset email and an invitation email arrive, the links work once, and after setting a password I can sign in; an invited user becomes ACTIVE.
- With `APP_MAIL_MODE=log` in development, the link appears in the console and nothing is sent; the `prod` profile refuses `log` mode and incomplete SMTP settings.
- No endpoint reveals whether an email exists; tokens are hashed, short-lived, single use, rate limited and never logged.
- All tests pass, and the README explains setup, the manual test and how to switch to SES or another provider.
