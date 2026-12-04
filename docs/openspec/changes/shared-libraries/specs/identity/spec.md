# identity specification (delta: shared-libraries)

## MODIFIED Requirements

### Requirement: OIDC login
The system SHALL authenticate users as a confidential OIDC client of the portal IdP (registration `idp`, authorization code flow with PKCE, scopes `openid profile`), configured through `portal.auth.idp.issuer`, `internal-url` (optional, base for server-to-server calls, default the issuer), `client-id` and `client-secret` (the keys of the shared library `javanix-common-identity`; environment variables `PORTAL_AUTH_IDP_*`), all required at startup (a blank value fails startup with a message naming the property). It SHALL NOT use issuer discovery, so startup does not depend on the IdP. The application SHALL implement the library's account SPI `PortalAccounts.loginOrCreate(profile, signUpLocale)`: a known identity refreshes its credential and returns the user, an unknown one creates the user and the credential in one transaction and publishes `UserCreatedEvent` once. All other rules of this requirement (the claims read, the callback, the failure behaviour) are those of the library and are unchanged.

#### Scenario: First login
- **WHEN** an unknown `sub` completes the flow
- **THEN** a user and an `oidc` credential are created, `UserCreatedEvent` is published once and a session starts

#### Scenario: Second login
- **WHEN** the same `sub` logs in again
- **THEN** the same user is used and no event is published

#### Scenario: Disabled user
- **WHEN** a disabled user returns from the IdP
- **THEN** the login fails generically and no session is created
