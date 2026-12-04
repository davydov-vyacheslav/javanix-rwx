# platform specification (delta: shared-libraries)

## ADDED Requirements

### Requirement: Shared libraries
The application SHALL take its OIDC login, session security, security headers, problem handling, request size limit, SPA resources and platform defaults from the portal's shared libraries `javanix-common-identity` and `javanix-common-web`, and its integration test kit from `javanix-common-testkit`, at exact versions pinned in `backend/gradle/libs.versions.toml`, resolved from the public Maven repository `https://davydov-vyacheslav.github.io/javanix-infrastructure/maven` without credentials.

#### Scenario: Build from a clean machine
- **WHEN** `./gradlew build` runs on a machine with no credentials and an empty Gradle cache
- **THEN** the three libraries are resolved from the public repository and the build succeeds

#### Scenario: Same behaviour
- **WHEN** the application runs with the libraries
- **THEN** the headers, cookies, problem codes and probes are those required by the requirements of this specification

### Requirement: Secrets as files named after the properties
The chart SHALL mount the secrets as files named after the Spring property they set: `spring.datasource.username`, `spring.datasource.password` and `portal.auth.idp.client-secret`; no secret value is an env var, a value or part of the ConfigMap, and the ConfigMap holds only non-secret settings under `portal:` (`auth.idp.*`, `apps-url`) and the app's own keys.

#### Scenario: Secrets are files
- **WHEN** the chart is rendered with the existing Secret names
- **THEN** the Deployment mounts the secrets as the files above, no secret value or env var for a secret exists, and no key starts with `rwx.auth` or `rwx.portal`

## MODIFIED Requirements

### Requirement: Content security policy for images
Every response SHALL carry a `Content-Security-Policy` header, produced by the library from `portal.security.*` and `portal.apps-url`, whose directives are, as a set: `default-src 'self'`; `script-src 'self'`; `style-src 'self' 'unsafe-inline'`; `img-src 'self' data:` plus `https://covers.openlibrary.org`, `https://archive.org`, `https://*.archive.org` (cover redirects: the first hop is the bare domain, which the wildcard does not match), `https://image.tmdb.org`, `https://avatars.githubusercontent.com` and, when `portal.apps-url` is set, the origin of that URL; `font-src 'self' data:`; `connect-src 'self'` plus the cover hosts (the service worker fetches the covers for its cache, and `fetch()` is checked against `connect-src`, every redirect hop included) and the origin of `portal.apps-url`; `worker-src 'self'`; `manifest-src 'self'`; `object-src 'none'`; `base-uri 'self'`; `form-action 'self'`; `frame-ancestors 'none'`. The order of the sources inside a directive is not significant.

#### Scenario: Header present
- **WHEN** any response (page, API, 404) is returned
- **THEN** it has the policy header with the directives above

#### Scenario: Portal origin
- **WHEN** `portal.apps-url` is `https://auth.example.com/apps.json`
- **THEN** `https://auth.example.com` is in `img-src` and `connect-src` and no other portal path is allowed

#### Scenario: Cover hosts for the service worker
- **WHEN** the policy is read
- **THEN** the four cover hosts are in both `img-src` and `connect-src`, and the avatar host is in `img-src` only

### Requirement: Portal runtime configuration
The app SHALL read `portal.apps-url` (public URL of the portal `apps.json`, empty when there is no switcher) and expose it to the signed-in client through `GET /api/v1/portal` (`{appsUrl}`, nullable, 401 without a session). Runtime configuration SHALL NOT be baked into the frontend build, because the same image runs in every environment.

#### Scenario: Configured
- **WHEN** `portal.apps-url` is set and a signed-in client calls `GET /api/v1/portal`
- **THEN** the response is 200 with that URL

### Requirement: Local development against the real IdP
Local runs SHALL use the real portal IdP (the portal's k3d environment `infrastructure/local/up.sh`): there SHALL be no dev login, mock user or auth mode switch. The database SHALL be the portal's CNPG cluster (database and role `rwx`), reached from a host `bootRun` through the portal's port-forward.

#### Scenario: No IdP
- **WHEN** the app is started without the `portal.auth.idp.*` settings
- **THEN** startup fails with a message naming the missing setting
