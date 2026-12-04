# platform specification (delta: security-hardening)

## MODIFIED Requirements

### Requirement: Content security policy for images
Every response SHALL carry a `Content-Security-Policy` header and a `Referrer-Policy: no-referrer` header. The policy SHALL be `default-src 'self'`; `script-src 'self'`; `style-src 'self' 'unsafe-inline'` (inline style attributes of the UI); `img-src` allowing `'self'`, `data:`, `https://covers.openlibrary.org`, `https://archive.org` and `https://*.archive.org` (cover redirects: the first hop is the bare domain, which the wildcard does not match), `https://image.tmdb.org`, `https://avatars.githubusercontent.com` (the IdP `picture` claim is a GitHub avatar URL) and, when `rwx.portal.apps-url` is set, the origin of that URL (the icons of the app switcher are served next to `apps.json`); `font-src 'self' data:`; `connect-src 'self'`, the cover hosts above (the service worker caches the covers with `fetch()`, which the browser checks against `connect-src`, not `img-src`, at every redirect hop) and, when `rwx.portal.apps-url` is set, its origin (the switcher fetches `apps.json`); `worker-src 'self'` (the service worker); `manifest-src 'self'`; `object-src 'none'`; `base-uri 'self'`; `form-action 'self'`; `frame-ancestors 'none'`. The policy SHALL NOT allow inline or remote scripts.

#### Scenario: Header present
- **WHEN** any response (page, API, 404) is returned
- **THEN** it has the policy header with every directive above and `Referrer-Policy: no-referrer`

#### Scenario: Portal origin
- **WHEN** `rwx.portal.apps-url` is `https://auth.example.com/apps.json`
- **THEN** `img-src` and `connect-src` contain `https://auth.example.com`

#### Scenario: No portal
- **WHEN** `rwx.portal.apps-url` is empty
- **THEN** `connect-src` is `'self'` and the cover hosts only

#### Scenario: Covers cached by the service worker
- **WHEN** the service worker fetches a cover for its cache
- **THEN** the policy allows it (verified in a browser: with `connect-src 'self'` alone the fetch fails)

## ADDED Requirements

### Requirement: Request body limit
The server SHALL reject a request body larger than `rwx.limits.max-body-bytes` (default 1048576) with 413 and the code `payload_too_large`, before authentication and before anything reads the body: by the announced `Content-Length`, and for a body of unknown length (chunked) by counting the bytes as they are read. Requests without a body are not limited.

#### Scenario: Announced length
- **WHEN** a POST announces a body above the limit, with or without a session
- **THEN** the response is 413 `payload_too_large` and nothing is stored

#### Scenario: Body of unknown length
- **WHEN** a body without a length grows beyond the limit while it is read
- **THEN** the request fails with 413 `payload_too_large`

#### Scenario: At the limit
- **WHEN** a body is exactly the limit
- **THEN** it is accepted

### Requirement: Per-user limits
Every list a user can grow SHALL have a bound per user, set by properties with defaults: `rwx.limits.max-books` (2000), `max-movies` (2000), `max-subscriptions` (500) and `max-licenses` (500). A create that would pass the bound SHALL be rejected with 422 and the code `limit_reached`, and nothing is stored. Only live items count (a deleted item frees its place). A create of an id that already exists is a repeat and is never refused by the bound.

#### Scenario: Bound reached
- **WHEN** a user has as many live subscriptions as the bound and creates another
- **THEN** the response is 422 `limit_reached` and the list is unchanged

#### Scenario: Repeat at the bound
- **WHEN** the same create of an existing id is repeated at the bound
- **THEN** the response is 200 with the stored item

#### Scenario: Deleting frees a place
- **WHEN** a user at the bound deletes an item and creates a new one
- **THEN** the create succeeds

#### Scenario: Other users
- **WHEN** one user is at a bound
- **THEN** other users are not affected

#### Scenario: Demo data
- **WHEN** a new account is created with the default bounds
- **THEN** its demo data is stored in full
