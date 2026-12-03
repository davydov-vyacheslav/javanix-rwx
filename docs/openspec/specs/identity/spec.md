# identity Specification

Who the acting user is, how they authenticate, and how their data is isolated.

## Status
- Delivered by changes `identity-github-oauth` (archived, GitHub OAuth) and `portal-integration` (Phase 7: OIDC through the portal IdP; GitHub is only the IdP's upstream and RWX has no GitHub code, OAuth App or auth-mode switch). There is no mock user, no dev login and no authentication bypass anywhere, including local development; local runs use the real IdP of the portal's k3d environment. Tests authenticate through a test-only helper and a stub issuer under `src/test` (see "Test authentication").
- Schema facts follow `V001__initial_schema.sql`: `users` holds only id and timestamps (plus `disabled_at`); display name, login and avatar live in `credentials.data`; timezone and locale live in `user_settings`. Contract facts follow `api/openapi.yaml` (`/auth/oidc/callback`; the login starts at Spring's `/oauth2/authorization/idp`, outside the contract; `/auth/logout`, `/portal`, `GET`/`PATCH`/`DELETE /me`, `GET /me/export`, `/settings`).

## Requirements

### Requirement: Current user abstraction
Domain modules SHALL obtain the acting user only through the published `CurrentUserProvider` (user id), resolved from the security context on every call, and SHALL NOT read user or credential storage or authentication configuration. A user that no longer exists or is disabled SHALL be treated as not authenticated. When there is no user, the provider SHALL signal not-authenticated, mapped to a 401 problem response.

### Requirement: Current user endpoint
`GET /api/v1/me` SHALL return the user id, display name (the IdP `name` claim, falling back to `preferred_username`) and avatar URL (the `picture` claim, nullable). It SHALL carry no settings.

#### Scenario: Name fallback
- **WHEN** the IdP profile has no `name`
- **THEN** `displayName` is the `preferred_username`

### Requirement: Per-user data isolation
Every user-owned table SHALL carry `user_id` and every query SHALL be scoped by it; repositories of user data SHALL expose only user-scoped finders. Accessing another user's record SHALL return 404, never 403. Every module SHALL have an integration test with two users (A and B) that exercises each endpoint with B against A's resource ids and expects 404 without data leakage.

Every endpoint returns 404 for another user's resource id. (The push phase may add a documented idempotent exception for deleting a push subscription, see `docs/openspec/changes/push-notifications/`.)

#### Scenario: Cross-user read
- **WHEN** user B requests a record id owned by user A
- **THEN** the response is 404

#### Scenario: Cross-user write
- **WHEN** user B updates or deletes a record id owned by user A
- **THEN** the response is 404 and A's record is unchanged

### Requirement: Client cache isolation
The client SHALL keep local data in a database named per user id (`rwx-<userId>`), opened after the current user is known.

#### Scenario: Two users, one device
- **WHEN** user B signs in on a device used by user A
- **THEN** B sees none of A's cached records

### Requirement: Users and credentials
The system SHALL model a user separately from its credentials; a user SHALL be able to own multiple credentials, currently only of type `oidc` (the schema CHECK allows nothing else) whose `external_id` is the IdP `sub`; a credential SHALL be unique by (type, external id). Credential `data` SHALL hold identity metadata only (login, name, avatar URL) and is not encrypted. A user with `disabled_at` set SHALL NOT be able to log in, and existing sessions of that user SHALL stop authenticating (401). The RWX user id SHALL be the RWX user's own id, never the IdP `sub`.

#### Scenario: Second credential
- **WHEN** a logged-in user links another credential
- **THEN** it is attached to the same user and the user id does not change

#### Scenario: Credential taken
- **WHEN** a credential already belongs to another user
- **THEN** linking fails with 409

#### Scenario: No auto-linking
- **WHEN** a new credential has a profile matching an existing user
- **THEN** it is not linked automatically

### Requirement: OIDC login
The system SHALL authenticate users as a confidential OIDC client of the portal IdP (registration `idp`, authorization code flow with PKCE, scopes `openid profile`), configured through `rwx.auth.idp.issuer`, `internal-url` (optional, base for server-to-server calls, default the issuer), `client-id` and `client-secret`, all required at startup (a blank value fails startup). It SHALL NOT use issuer discovery, so startup and live sessions do not depend on IdP availability. The browser flow starts at `/oauth2/authorization/idp` and returns on `/api/v1/auth/oidc/callback`. The ID token SHALL be validated (signature through the IdP JWKS, `iss` equal to the configured issuer, `aud` containing the client id, expiry, `nonce`, `state` in the pre-auth session). The user SHALL be identified by `sub`, never by login or name; `preferred_username` is required and a token without `sub` or `preferred_username` is a failed login. The first successful login SHALL create the user and an `oidc` credential: sign-up is open, there is no allow-list or invitation, and the sign-up locale is derived from the callback's Accept-Language (`en` if unknown). After success the browser SHALL be redirected to `/`. RWX keeps its own session; the IdP token is used once.

#### Scenario: First login
- **WHEN** an unknown `sub` completes the flow
- **THEN** a user and an `oidc` credential are created, `UserCreatedEvent` is published once and a session starts

#### Scenario: Second login
- **WHEN** the same `sub` logs in again
- **THEN** the same user is used and no event is published

#### Scenario: Renamed profile
- **WHEN** a known `sub` logs in with a new `preferred_username`, `name` or `picture`
- **THEN** the same user is used and the credential metadata is updated

#### Scenario: Disabled account
- **WHEN** a known `sub` whose user is disabled completes the flow
- **THEN** no session starts and the browser is redirected to the generic `/login?error`

#### Scenario: Any other login failure
- **WHEN** the user cancels at the IdP, `state` or `nonce` is missing, wrong or replayed, the ID token has a wrong issuer, audience, signature or expiry, a required claim is missing, or the IdP fails
- **THEN** no session is created and the browser is redirected to `/login?error`; there are no distinct reasons and no 400

#### Scenario: Forged callback while signed in
- **WHEN** a failing callback arrives with a signed-in session cookie
- **THEN** that session stays valid

#### Scenario: IdP down at startup
- **WHEN** the app starts while the IdP is unreachable
- **THEN** it starts and becomes ready; only new sign-ins fail

### Requirement: Sessions and CSRF
The system SHALL use server-side sessions (Spring Session JDBC) with an opaque id in an HttpOnly, SameSite=Lax cookie (Secure except on localhost), 30-day rolling idle timeout. Mutating requests SHALL require a CSRF token (double-submit, header `X-XSRF-TOKEN`); safe GET requests SHALL NOT. The API is same-origin, so CORS SHALL NOT be enabled.

#### Scenario: Missing CSRF token
- **WHEN** an authenticated POST has no valid CSRF token
- **THEN** the request is rejected with 403 and nothing changes

#### Scenario: Rolling session
- **WHEN** the user is active within 30 days of the last request
- **THEN** the session stays valid

### Requirement: Logout
`POST /api/v1/auth/logout` SHALL invalidate the RWX session, expire the `SESSION` cookie and return 200 with `{redirectUrl}`: the IdP end-session URL carrying the stored ID token as `id_token_hint`, and `post_logout_redirect_uri` `{baseUrl}/` (no `state`); or `/` when there is no session or no stored ID token. It SHALL be idempotent: without a valid session it also returns 200 with `/`, and the CSRF token is required only when a session exists. The client SHALL navigate the browser to `redirectUrl`. The ID token is the only IdP token kept in the session; the access token SHALL NOT be stored.

#### Scenario: Logout
- **WHEN** the user logs out
- **THEN** the session id no longer authenticates, the response carries the end-session URL, and the browser navigates there and returns to `/` showing the sign-in page

#### Scenario: No session
- **WHEN** logout is called without a valid session
- **THEN** the response is 200 with `redirectUrl` `/`

#### Scenario: IdP unreachable at logout
- **WHEN** the IdP does not answer the end-session navigation
- **THEN** the RWX session is already ended

### Requirement: Login page and home
The SPA SHALL show, to a signed-out visitor, a login page with a single "Sign in" button (strings in en, ru, uk by device locale) that navigates the browser to `/oauth2/authorization/idp`; a `/login?error` return SHALL show one generic failure message. A signed-in visitor SHALL see the application shell (see `app-shell`).

#### Scenario: Signed-out visit
- **WHEN** `GET /me` returns 401
- **THEN** only the login page is shown, with no other navigation

#### Scenario: Signed-in visit
- **WHEN** `GET /me` returns the user
- **THEN** the application shell is shown and the per-user local database `rwx-<userId>` is opened where it exists

#### Scenario: Logout
- **WHEN** the user taps Sign out
- **THEN** `POST /auth/logout` is called, the browser navigates to the returned URL and the login page is shown after the return

### Requirement: Test authentication
Automated tests SHALL authenticate without any production bypass: a helper under `src/test` creates a user, an `oidc` credential, a `user_settings` row and a real session (or security context) directly through the identity module's test fixtures; the login flow itself is tested against a stub issuer under `src/test` that signs ID tokens with a test key. No production class, profile, property or endpoint SHALL exist for logging in without the IdP.

#### Scenario: No bypass
- **WHEN** the production jar runs with any profile
- **THEN** the only way to obtain a session is the IdP callback

### Requirement: Account data export and deletion
A signed-in user SHALL be able to delete the account (`DELETE /api/v1/me`, from Settings with a confirmation); the user and all of the user's data SHALL be deleted (cascade) and the session ended. Deletion is permanent. Before that, the user SHALL be able to export all own data (`GET /api/v1/me/export`, from Settings): a machine-readable JSON download of the profile, settings and chosen default data sources; media items and reminders join the export in their phases (license keys included then, since it is the owner's own data and the request is authenticated); it never includes a data source API key or session data. The export is a data-portability duty of open sign-up, not a media feature.

#### Scenario: Export
- **WHEN** the user requests the export
- **THEN** the response is 200 with a JSON file containing only that user's live records, and another user's data is never included

#### Scenario: Delete account
- **WHEN** the user confirms account deletion
- **THEN** the response is 204, every row of the user is gone, and later requests with the old session are 401
