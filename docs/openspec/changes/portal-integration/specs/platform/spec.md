# platform Specification (delta: portal-integration)

Written against `docs/openspec/specs/platform` plus the pending `ops-helm-chart` delta. When `ops-helm-chart` is archived its requirement "Deployment packaging" is dropped (superseded by the one below); its other requirements (health and management port, schema management and isolation, structured logs, build version, container image) survive unchanged.

## MODIFIED Requirements

### Requirement: Service worker scope
The app SHALL register one service worker, `/sw.js` with scope `/`, in production builds only. It SHALL precache the built shell (`index.html`, hashed assets, icons, placeholder images) and answer in-scope navigations with the precached `index.html`, except paths under `/api/`, `/actuator` and `/oauth2/`, which always go to the network (the login start `/oauth2/authorization/idp` and the callback `/api/v1/auth/oidc/callback` are among them). It SHALL cache at runtime only image requests to `covers.openlibrary.org` and `image.tmdb.org` (cache-first, opaque responses accepted, at most 150 entries, 30 days, purged on quota error). It SHALL NOT cache or answer any `/api`, `/actuator` or `/oauth2` request, any other cross-origin request (the portal `apps.json` included) or any user data. The worker SHALL NOT call `skipWaiting` on its own. It is the single worker that later carries Web Push handlers.

#### Scenario: Offline launch
- **WHEN** the installed app is launched without network
- **THEN** the shell loads from the precache and the "Can't reach the server" state is shown (no data is served)

#### Scenario: Sign-in is not intercepted
- **WHEN** the user taps Sign in (navigation to `/oauth2/authorization/idp`) or returns from the IdP to the callback
- **THEN** the request reaches the server and is not answered with the cached shell

#### Scenario: Cover seen before
- **WHEN** a cover from `covers.openlibrary.org` was shown earlier and the network is gone
- **THEN** it is shown from the cover cache

#### Scenario: API is never cached
- **WHEN** the app requests `/api/v1/books` while offline
- **THEN** the request fails at the network and nothing is served from a service worker cache

### Requirement: Content security policy for images
Every response SHALL carry a `Content-Security-Policy` header whose `img-src` allows `'self'`, `data:`, `https://covers.openlibrary.org`, `https://archive.org` and `https://*.archive.org` (cover redirects: the first hop is the bare domain, which the wildcard does not match), `https://image.tmdb.org`, `https://avatars.githubusercontent.com` (the IdP `picture` claim is a GitHub avatar URL) and, when `rwx.portal.apps-url` is set, the origin of that URL (the icons of the app switcher are served next to `apps.json`), and which sets `object-src 'none'`, `base-uri 'self'` and `frame-ancestors 'none'`. Script, style and connect directives are not set in this change.

#### Scenario: Header present
- **WHEN** any response (page, API, 404) is returned
- **THEN** it has the policy header with the image sources above

#### Scenario: Portal origin
- **WHEN** `rwx.portal.apps-url` is `https://auth.example.com/apps.json`
- **THEN** `img-src` contains `https://auth.example.com`

## ADDED Requirements

### Requirement: Deployment on the portal
The Helm chart `deploy/chart` SHALL be built on the `portal-lib` library chart (Deployment, Service and Ingress from the library; non-secret settings in a ConfigMap rendered as Spring configuration; secrets mounted as files named after the Spring property they set and imported with `configtree:`), SHALL run one replica (`values.schema.json` rejects more) and SHALL be released together with the image: the chart `version` and `appVersion` equal the release tag and the default image tag is `Chart.appVersion`. It SHALL contain no database, no backup job, no `postgresql.mode`, no monitoring objects and no secret values; no secret SHALL appear in values, the ConfigMap or the environment. The database SHALL be a database and role of the platform's PostgreSQL cluster reached through a Secret with `username` and `password` and non-secret host, port and name values; the app SHALL use schema `public` of its own database unless `rwx.db.schema` is set (no deployment sets it; the setting and its isolation test are kept). The OIDC client secret SHALL come from a Secret mounted as the file `rwx.auth.idp.client-secret`. Deployment SHALL be a `helm upgrade --install` of the OCI chart with the version pinned (never a moving tag); the portal has no GitOps controller since 2026-12-02. The contract with the platform is `docs/infra-contract.md` version 2.

#### Scenario: More than one replica
- **WHEN** the chart is rendered with `replicaCount: 2`
- **THEN** the values schema rejects it

#### Scenario: Secrets are files
- **WHEN** the chart is rendered with the existing Secret names
- **THEN** the Deployment mounts the secrets as files `spring.datasource.username`, `spring.datasource.password` and `rwx.auth.idp.client-secret`, no secret value or env var for a secret exists, and the ConfigMap holds only non-secret settings

#### Scenario: No database objects
- **WHEN** the chart is rendered with any values
- **THEN** it contains no StatefulSet, CronJob, PersistentVolumeClaim or Secret

#### Scenario: One version
- **WHEN** CI packages the chart for tag `v1.2.3`
- **THEN** the chart `version` and `appVersion` are `1.2.3` and the default image is `ghcr.io/davydov-vyacheslav/rwx:1.2.3`

### Requirement: Portal runtime configuration
The app SHALL read `rwx.portal.apps-url` (public URL of the portal `apps.json`, empty when there is no switcher) and expose it to the signed-in client through `GET /api/v1/portal` (`{appsUrl}`, nullable, 401 without a session). Runtime configuration SHALL NOT be baked into the frontend build, because one image is promoted between environments.

#### Scenario: Configured
- **WHEN** `rwx.portal.apps-url` is set and a signed-in client calls `GET /api/v1/portal`
- **THEN** the response is 200 with that URL

#### Scenario: Not configured
- **WHEN** the property is empty
- **THEN** `appsUrl` is null

#### Scenario: Signed out
- **WHEN** the call has no session
- **THEN** the response is 401

### Requirement: Local development against the real IdP
Local runs SHALL use the real portal IdP (the portal's k3d environment `infrastructure/local/up.sh`): there SHALL be no dev login, mock user or `rwx.auth.mode` switch. The database SHALL be the portal's CNPG cluster (database and role `rwx`), reached from a host `bootRun` through a port-forward script; the repository SHALL contain no docker compose files and no standalone Postgres for local runs. Automated tests SHALL keep using Testcontainers with real Postgres. `docs/dev-notes.md` SHALL document the one supported path.

#### Scenario: No IdP
- **WHEN** the app is started without the `rwx.auth.idp.*` settings
- **THEN** startup fails with a message naming the missing setting
