# identity specification (delta: security-hardening)

## MODIFIED Requirements

### Requirement: Sessions and CSRF
The system SHALL use server-side sessions (Spring Session JDBC) with an opaque id in an HttpOnly, SameSite=Lax cookie (Secure when the request arrived over https, as seen through `X-Forwarded-Proto`, so not on plain localhost), a 30-day timeout (`spring.session.timeout`) that is rolling on the server. The cookie is written once, when the session is created, so its `Max-Age` SHALL equal that timeout (30 days from sign-in by default) and follow it when it is changed; after that the user signs in again. Mutating requests SHALL require a CSRF token (double-submit, header `X-XSRF-TOKEN`; the `XSRF-TOKEN` cookie is readable by script, SameSite=Lax and Secure over https); safe GET requests SHALL NOT. The API is same-origin, so CORS SHALL NOT be enabled.

#### Scenario: Missing CSRF token
- **WHEN** an authenticated POST has no valid CSRF token
- **THEN** the request is rejected with 403 and nothing changes

#### Scenario: Rolling session
- **WHEN** the user is active within 30 days of the last request
- **THEN** the session stays valid

#### Scenario: Behind a proxy that terminates https
- **WHEN** the request carries `X-Forwarded-Proto: https`
- **THEN** the `SESSION` cookie has `Secure`, `HttpOnly` and `SameSite=Lax`, and the `XSRF-TOKEN` cookie has `Secure`

#### Scenario: Cookie lifetime follows the timeout
- **WHEN** `spring.session.timeout` is changed
- **THEN** the `Max-Age` of a new `SESSION` cookie is that many seconds

## ADDED Requirements

### Requirement: Safe log of a failed sign-in
A failed sign-in SHALL be logged with the exception class and the OAuth error code only when the code is one of the standard OAuth 2.0 and OpenID Connect codes; any other value (it comes from the request) SHALL be logged as `other`. Messages, provider bodies and request values SHALL NOT be logged.

#### Scenario: Standard code
- **WHEN** the provider answers the callback with `error=access_denied`
- **THEN** the log line contains `access_denied`

#### Scenario: Forged value
- **WHEN** the `error` parameter of a forged callback holds a long text or a line break
- **THEN** the log line contains `other` and nothing of the value
