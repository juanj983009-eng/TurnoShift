# Local Password Recovery Implementation Plan

> **For agentic workers:** Implement in this session, task by task. Steps use checkbox syntax for tracking.

**Goal:** Let a user recover an activated demo account with a one-time password link, without changing organization data.

**Architecture:** Extend the existing `password_reset_tokens` lifecycle with a real `PASSWORD_RESET` purpose. The anonymous request endpoint returns an indistinguishable response for all accounts and exposes the link only under Spring's `local` profile; consuming the token updates the password and revokes sessions atomically. The existing setup page will handle both initial setup and recovery tokens.

**Tech Stack:** Spring Boot, JDBC, SQL Server, React, TypeScript, Vite.

**Spec:** `docs/superpowers/specs/2026-11-27-recuperacion-local-acceso-design.md`

## Global Constraints

- Generate 256-bit random URL-safe tokens; store only SHA-256 token hashes; expire them after a short lifetime.
- Enforce generic recovery responses; reveal a link only in the local development profile.
- Enforce existing password policy and Argon2id hashing; invalidate old sessions by incrementing `auth_version`.
- Never log raw token, link, password, or password hash.
- Keep tenant isolation in all user lookup and token update queries.
- Do not alter organization, employee, or schedule records.
- No tests are added or run in this change; perform a compile/build check only.

## Review Focus

- Unknown organization, email, inactive account, and active account must not be distinguishable from the request response outside local link data.
- Initial setup tokens must remain valid only when the user's password is null.
- Password reset tokens must remain valid only when the user's password is already set.
- Expired, revoked, consumed, wrong-purpose, or cross-organization tokens must not update credentials.
- Repeated recovery requests must revoke old unconsumed reset tokens for that account.

---

### Task 1: Purpose-aware token eligibility and consumption

**Files:**
- Modify: `backend/src/main/java/com/turnoshift/identity/domain/PasswordResetTokenRepository.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/domain/ResetTokenPurpose.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/infrastructure/persistence/JdbcPasswordResetTokenRepository.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/application/InspectResetToken.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/application/ConsumeResetToken.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/domain/TokenInspectionCandidate.java`

**Interfaces:**
- Add tenant-scoped lookup for recovery by normalized organization code and email, returning only organization/user IDs and active/password state.
- Parameterize token inspection and consumption by `ResetTokenPurpose`; preserve existing INITIAL_SETUP semantics.

- [ ] Add guarded SQL lookups for active organization/user and password presence; no raw credential data is selected.
- [ ] Make inspection/consumption eligibility depend on purpose: `INITIAL_SETUP` requires no existing password; `PASSWORD_RESET` requires one.
- [ ] Keep all SQL parameterized, tenant-scoped, and single-use/expiry/revocation guarded.
- [ ] Review repository paths for no cross-tenant fallback.

### Task 2: Recovery issuance and atomic credential update

**Files:**
- Create: `backend/src/main/java/com/turnoshift/identity/application/IssuePasswordResetToken.java`
- Create: `backend/src/main/java/com/turnoshift/identity/domain/PasswordResetTokenEmission.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/application/TransactionalInitialPasswordSetupApplier.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/domain/AppUserPasswordRepository.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/infrastructure/persistence/JdbcAppUserPasswordRepository.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/infrastructure/IdentityConfiguration.java`

**Interfaces:**
- `IssuePasswordResetToken.issue(String organizationCode, String email) -> Optional<PasswordResetTokenEmission>`
- Extend the transactional applier to accept the token purpose and update existing passwords only for reset-purpose tokens.

- [ ] Issue 256-bit tokens with the configured short expiry, revoking only previous unconsumed `PASSWORD_RESET` tokens.
- [ ] Prepare/validate/hash new password with existing policy and Argon2 flow before entering the transaction.
- [ ] Consume token, write password, increment `auth_version`, and revoke remaining reset/setup tokens atomically.
- [ ] Preserve initial-setup behavior and results.

### Task 3: Anonymous recovery HTTP contract and local-only link

**Files:**
- Create: `backend/src/main/java/com/turnoshift/identity/infrastructure/web/PasswordResetRequest.java`
- Create: `backend/src/main/java/com/turnoshift/identity/infrastructure/web/PasswordResetRequestController.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/infrastructure/security/PasswordResetRateLimiter.java`
- Modify: `backend/src/main/java/com/turnoshift/identity/infrastructure/security/InMemoryPasswordResetRateLimiter.java`
- Modify: `backend/src/main/java/com/turnoshift/security/SecurityConfig.java`
- Modify: `backend/src/main/java/com/turnoshift/security/SessionRevalidationFilter.java`
- Modify: `backend/src/main/resources/application-local.properties`

**Interfaces:**
- `POST /api/v1/auth/password-reset/request` with `{ organizationCode, email }` returns the same generic success body for all requests.
- Local profile may include `resetLink` only for a matching active account; other profiles never include a token/link in response.

- [ ] Add request rate limiting by client IP, separate from inspect and completion limits.
- [ ] Require JSON and CSRF consistently with anonymous auth endpoints; return `Cache-Control: no-store`.
- [ ] Build local link using the setup base URL and token fragment; avoid logging token/link or exposing account existence in message text.
- [ ] Register endpoint exemptions with security/session-revalidation rules.

### Task 4: Login and setup UI flow

**Files:**
- Modify: `frontend/src/api/authApi.ts`
- Modify: `frontend/src/pages/login/LoginPage.tsx`
- Modify: `frontend/src/pages/login/LoginPage.css`
- Modify: `frontend/src/pages/setup/SetupPage.tsx`

**Interfaces:**
- `authApi.requestPasswordReset({ organizationCode, email })` returns generic status plus optional development-only `resetLink`.
- Login page opens a compact recovery form prefilled with organization/email; setup page consumes `PASSWORD_RESET` tokens and returns user to sign-in after success.

- [ ] Add accessible “¿Olvidaste tu contraseña?” action without changing the normal login path.
- [ ] Show identical generic confirmation regardless of account existence; in local profile, show the returned link with a copy/open action.
- [ ] Preserve the token only in the URL fragment and volatile memory; clear it immediately from the URL after inspection or completion.
- [ ] Use “contraseña restablecida” for recovery tokens and current “contraseña configurada” wording for initial setup.

### Task 5: Verify changed modules

**Files:**
- Inspect: `backend/` and `frontend/` build configuration.

- [ ] Run backend compile/package with tests skipped (no test suite execution).
- [ ] Run frontend production build.
- [ ] Review final diff for profile gating, generic responses, secret leakage, CSRF, tenant isolation, and no unrelated files.
- [ ] Report build results and provide the exact local recovery steps without printing a token in chat or tool output.
