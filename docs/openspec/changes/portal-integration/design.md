# Design: portal-integration (Phase 7)

Read `proposal.md` first. Portal sources read for this design: `proj-javanix-portal/infrastructure/{CLAUDE.md, authServer/README.md, authServer/TODO.md, authServer/chart, charts/portal-lib, charts/postgres, gitops, local/up.sh}` and `ui-widgets/{CLAUDE.md, README.md, TODO.md, docs/apps-json.md, src/AppShell.tsx}`. Statements about Spring behaviour that were not run are marked (verify).

## 1. Constraints (owner decisions 2026-12-02, not re-litigated)
IdP-only login, no `github` mode, no GitHub code or settings in RWX, `credentials.type = oidc`, no link by `github_id`; chart rebuilt on `portal-lib`; embedded Postgres, the `pg_dump` CronJob and `postgresql.mode` deleted; local dev through the portal k3d (`local/up.sh`) for the IdP and the database (no compose Postgres, owner 2026-12-02); phones keep the bottom tab bar and show no app switcher; package `@davydov-vyacheslav/widgets` from GitHub Packages; `proj-skill` untouched. Still true: no mock user or bypass, one image, one replica, V001 edited in place until the first deploy.

## 2. Contract with the IdP (what RWX needs, as portal prerequisites A2 and A3)

### 2.1 Client registration (A3), one per environment
```yaml
rwx:                                   # internal id, never renamed
  registration:
    client-id: rwx
    client-authentication-methods: client_secret_basic
    authorization-grant-types: [authorization_code]     # no refresh_token, see below
    redirect-uris: [https://<rwx-host>/api/v1/auth/oidc/callback]
    post-logout-redirect-uris: [https://<rwx-host>/]
    scopes: [openid, profile]
  require-proof-key: true
  require-authorization-consent: false
```
Secret: `{bcrypt}` in the IdP's `auth-server-clients` SealedSecret (key `rwx`); the plain value goes into RWX's own Secret `rwx-oidc`. Local environment registers two redirect URIs: `http://localhost:8080/api/v1/auth/oidc/callback` (bootRun on the host) and `http://rwx.localhost:9000/api/v1/auth/oidc/callback` (RWX installed in the k3d cluster).

Decisions against the draft:
- **Callback path.** The draft proposed Spring's default `/login/oauth2/code/idp`. It is under `/login`, which is also the SPA route, so the service worker would need a new navigation denylist entry and the generic SPA fallback must be bypassed. `/api/v1/auth/oidc/callback` sits under `/api/`, already denied for the worker and already the shape of the current GitHub callback (`redirectionEndpoint` base URI, constant generated from the contract). Recommended; one line to change if the owner prefers the default.
- **No refresh token.** The ID token is used once at login; RWX keeps its own session. Registering only `authorization_code` means the IdP stores no refresh token for RWX (the chart default grants both; the client overrides it).
- Scopes `openid profile`; no `offline_access`, no `email` (RWX has no use for it, PII minimal).

### 2.2 Claims (A2: the IdP TODO says `profile` is undecided; this is what RWX needs)
In the ID token (Spring Authorization Server derives the userinfo response from the ID token claims by scope, so one customizer covers both):

| Claim | Source at the IdP | RWX use |
|---|---|---|
| `sub` | internal user UUID (exists) | `credentials.external_id`, the only identity key |
| `preferred_username` | GitHub login | `credentials.data.login`, display fallback; required |
| `name` | GitHub name, absent when empty | display name (falls back to `preferred_username`) |
| `picture` | GitHub `avatar_url` | `Me.avatarUrl`, `credentials.data.avatar_url` |

`github_id` is not requested and not used. A token without `sub` or `preferred_username` is an invalid profile and fails the login generically (no placeholder name: nothing produces that case once A2 is done). RWX reads the claims from the ID token and does not need the userinfo call; Spring's OIDC user service may still call it when the scopes ask for it (verify) and it must then be reachable at the internal URL (2.3) or disabled by registration without a user-info URI.

### 2.3 Public URL versus in-cluster URL (finding)
The IdP runs with a fixed `issuer` (public, e.g. `https://auth.<domain>` or `http://localhost:9000` locally) and builds every endpoint in its discovery document from it. From inside a pod the public URL is often unreachable (k3d: `localhost:9000` is the pod itself) and a discovery request to the in-cluster address returns an `issuer` that differs from the requested one, which Spring's `ClientRegistrations.fromIssuerLocation` rejects. Boot's `issuer-uri` property also triggers discovery at startup (eager, verify), which would make RWX fail to start while the IdP is down and contradicts F6.

Decision: no discovery. One small `@ConfigurationProperties("rwx.auth.idp")` record and one `ClientRegistrationRepository` bean built with `ClientRegistration.withRegistrationId("idp")`:

| Property | Env (chart: ConfigMap or file) | Meaning |
|---|---|---|
| `issuer` | ConfigMap | public issuer, validated against the ID token `iss`; browser-facing `authorization_uri = issuer + /oauth2/authorize`, end-session URI `issuer + /connect/logout` |
| `internal-url` | ConfigMap, optional | base for the server-side calls (`/oauth2/token`, `/oauth2/jwks`, userinfo); default `issuer` |
| `client-id` | ConfigMap | `rwx` |
| `client-secret` | Secret file named `rwx.auth.idp.client-secret` (`configtree:`) | |

All four are required at startup (fail fast on blank, like the former GitHub credentials). The end-session endpoint is set as provider configuration metadata of the registration so `OidcClientInitiatedLogoutSuccessHandler` can find it (verify). The Spring Authorization Server endpoint paths above are its defaults (`/oauth2/authorize`, `/oauth2/token`, `/oauth2/jwks`, `/connect/logout`); the IdP does not override them (verify against the running IdP in B1).

Local reachability: bootRun on the host reaches `http://localhost:9000` for both URLs (`internal-url` unset). A plain Docker container cannot (its `localhost` is itself, and `host.docker.internal:9000` carries a Host header that Traefik's host rule `localhost` does not match), which is one reason compose is deleted (6.4). RWX inside the k3d cluster uses `internal-url` = the in-cluster IdP service and the public issuer as configured for that environment (6.4). Both RWX (`localhost:8080`) and the IdP (`localhost:9000`) share the cookie jar of host `localhost` (cookies ignore ports); the names differ (`SESSION` against `JSESSIONID`), so there is no clash, but check `XSRF-TOKEN` in B1.

## 3. Identity changes (module `identity`)

- Replace `identity.internal.github` (`GithubOAuth2UserService`, `LoginSuccessHandler` stays if it only redirects to `/`) by an `identity.internal.oidc` user service on Spring's `OidcUserService` result: build the profile from the ID token claims, call `AccountService.loginOrCreate` (unchanged: user and credential created in one transaction under the existing user lock, `UserCreatedEvent` only for new users, `AccountDisabledException` becomes the generic failure), return `UserPrincipal`. `ExternalProfile.provider` becomes the constant `oidc`: drop the field if nothing else reads it (review lessons 5 and 9).
- Sign-up locale: unchanged (Accept-Language of the callback navigation, static `AcceptHeaderLocaleResolver` helper moves with the service).
- `SecurityConfig`: registration id `idp`; login start `/oauth2/authorization/idp` (outside the contract, as today); `redirectionEndpoint` base URI `AuthApi.PATH_OIDC_LOGIN_CALLBACK`; permit matchers renamed; the pre-auth session repository, the discarding authorized-client repository, the generic failure handler and the CSRF set-up stay. PKCE: the existing spec says Spring applies it by default for this client; the IdP requires it for every client, so B1 asserts the stub rejects a code exchange without a verifier (verify the Spring 7 default; otherwise add `OAuth2AuthorizationRequestCustomizers.withPkce()`, a platform facility).
- Deleted: `rwx.github.*` and `spring.security.oauth2.client.registration.github` in `application.yaml` and `src/test/resources/application.properties`, `GithubStub`, `GithubLoginTests`, `GithubSignUpLocaleTests`, GitHub wording in comments and specs. The CSP image host `avatars.githubusercontent.com` stays: the `picture` claim is a GitHub avatar URL.
- V001 edited in place: `credentials` CHECK `type IN ('oidc')`, table and column comments (`external_id` = IdP `sub`; `data` = login, name, avatar_url). `dev-seed.sql` and the dev notes stop mentioning GitHub credentials.
- Session: Spring Session JDBC unchanged, 30 days rolling, independent of the IdP session and of IdP token lifetimes.

### 3.1 Logout (changes the 204 contract)
SAS RP-initiated logout requires `id_token_hint` and a registered `post_logout_redirect_uri`. RWX therefore keeps the raw ID token string in the session (a deliberate exception to "nothing from the IdP in the session": it is an identity assertion of the signed-in user, short-lived, not usable against any RWX or IdP API; the access token is still discarded). Flow:
1. SPA `POST /api/v1/auth/logout` with CSRF (as today).
2. Logout success handler (subclass of `OidcClientInitiatedLogoutSuccessHandler`, platform first, overriding only the response) builds `end_session_endpoint?id_token_hint&post_logout_redirect_uri={baseUrl}/` (no `state`: owner decision, nothing would verify it), the session is invalidated and the `SESSION` cookie expired, and the response is `200 {"redirectUrl": "..."}`. A plain 302 would be followed by `fetch` cross-origin and fail.
3. Without a session or without a stored ID token (idempotent call) the response is `200 {"redirectUrl": "/"}`.
4. The SPA assigns `window.location` to `redirectUrl` (a full navigation clears the in-memory query cache and the per-user state, replacing today's manual clearing).

Risk (A2 must settle, E1 verifies): the IdP deletes `oauth2_authorization` rows after a day of staleness, and SAS looks the hint up through that row. A user logging out of a 30-day RWX session may then reach an IdP error page. RWX has already ended its own session at that point, so the failure is cosmetic but the IdP session may survive, and RWX sign-in would be silent for the next person on a shared device. The IdP TODO also lists "ending the IdP session" as not implemented. A2 requires: end-session ends the IdP browser session and tolerates a stale hint (or the IdP retention covers the longest RWX session). Until then the exit criterion E1 stays red.

### 3.2 Disabled users and sessions
`users.disabled_at` in RWX keeps its meaning (403-style generic failure at login, existing sessions stop authenticating). Disabling at the IdP blocks new logins only and RWX sessions survive up to 30 days (F6). Acceptable now; revisit with the IdP's "revoke authorizations" TODO.

## 4. OpenAPI delta (implementation tasks edit `api/openapi.yaml`)
- `info.description` and tag `auth`: authentication is OIDC through the portal IdP; the browser starts at Spring's `/oauth2/authorization/idp` (outside the contract) and returns on `/auth/oidc/callback`.
- Remove path `/api/v1/auth/github/callback` (`githubLoginCallback`). Add `/api/v1/auth/oidc/callback`, operationId `oidcLoginCallback`, same shape (query `code`, `state`, `error`; 302 to `/` or `/login?error`; `SESSION` cookie on success). Generated constant `AuthApi.PATH_OIDC_LOGIN_CALLBACK`.
- `/api/v1/auth/logout`: `204` replaced by `200` with schema `LogoutResult { redirectUrl: string (uri-reference), required }`; description per 3.1; `403` unchanged.
- `Me.displayName` description: "IdP `name` claim, falling back to `preferred_username`". `Me` fields unchanged.
- New `GET /api/v1/portal`, tag `portal`, operationId `getPortal`, session required (401 otherwise), `200 Portal { appsUrl: string (uri), nullable }`. It is the runtime configuration the one-image SPA needs (the image is promoted unchanged between environments, so a build-time `VITE_APPS_URL` is rejected). Served by `identity` next to the other portal-facing settings (property `rwx.portal.apps-url`, empty = no switcher). Alternative: a nullable `appsUrl` on `Me`; rejected as mixing "who the user is" with deployment config, kept as the owner's option (open question 3, rationale in 4.1). No other portal data is needed: the current app id is the constant `rwx`, the fallback list is RWX itself at `location.origin`.
- Both `Problem`-style codes untouched; no new problem code.

### 4.1 Why `GET /api/v1/portal` (rationale for the owner's decision; open question 3)
What it carries: one value, the public URL of the portal's `apps.json` (`appsUrl`), which the widgets switcher fetches. The URL differs per environment (local `http://localhost:9000/apps.json`, prod `https://auth.<domain>/apps.json`) and the same image is promoted unchanged between environments.

What breaks without a runtime source: the switcher has no URL. The shell would fall back to the static list (RWX only), so the switcher shows nothing useful; or the value is wrong for the environment (a build-time URL baked for prod appears on local and vice versa), and each environment change needs a rebuild.

Alternatives and their costs:
| Option | Cost |
|---|---|
| Dedicated `GET /api/v1/portal` (current design) | one endpoint, one schema, one controller, one test set; a request after login before the switcher appears (the shell renders without it meanwhile) |
| Nullable `appsUrl` on `Me` | no new endpoint or tag, one field; mixes deployment config into the identity payload, and `Me` is fetched on every session check so the field travels with it. Smallest change; the contract still needs one schema field and one backend property read in `identity` |
| Build-time `VITE_APPS_URL` | zero runtime code; breaks one-image promotion (a rebuild per environment, a different image digest in prod than the one tested locally). Rejected by the platform spec for that reason |
| Inject into `index.html` at serve time (placeholder or inline `window.__CONFIG__`) | no extra request, works before sign-in; needs a templating step in the Spring static handler or a small filter, conflicts with the Workbox precache of `index.html` (the precached copy would carry the first environment's value, stale after a move), and with a strict CSP in Phase 9 (inline script) unless a `<meta>` tag is used |
| Derive it from something else (`location.origin` of RWX plus a convention such as `auth.` replaced for the host, or the OIDC `issuer`) | no new config; couples the app to a hostname convention that holds in prod but not locally (`localhost:8080` against `localhost:9000`), and the issuer is a backend value the SPA does not see (it would need exposing anyway, which is the same endpoint). A guess that fails silently |
| A static `/portal.json` file served by the chart (ConfigMap mounted over a static asset) | runtime, no controller; the worker precaches static assets and would pin it, so it needs an exclusion; chart and static handler coupling for one string |

Recommendation unchanged: the dedicated endpoint, or `appsUrl` on `Me` if the owner wants zero new endpoints (both are one task-sized change in B3 and the frontend reads either). The decision does not block B1, B2, F1 or DV tasks; it blocks B3's contract text and F3's data source.

## 5. Frontend (capability `app-shell`)

### 5.1 What the widgets provide (read from the source)
`AppShell` (skip link, `AppHeader`, `SideNav` in an `aside` from `md` or a modal drawer below, `main`), `hideChrome` (renders only `children` in `main`), props `nav`, `activeNavId`, `onNavigate(item, event)`, `appsUrl`, `appsFallback`, `currentAppId`, `user {name, avatarUrl}`, `onLogout`, `profileLinks`, `actions`, `labels`, `logo`. Facts that decide the design:
- The drawer button shows when `nav` is non-empty and the viewport is below `md`; the switcher shows whenever `appsUrl` is set. Both can therefore be switched off from the app by passing neither below `md`: no package change is needed for decision 5.
- Frame model: page scroll (`min-height: 100dvh`, sticky sidebar). RWX today is `h-dvh overflow-hidden` with inner scrollers and a sticky table header. This is the main integration risk (5.3).
- Tokens match RWX's names (`--bg --surface --surface-2 --text --text-2 --separator --accent --on-accent --accent-soft`), so no adapter is needed; dark follows `prefers-color-scheme`, the `data-theme` override is read too.
- The only network call is `apps.json` (`credentials: 'omit'`), cached by the component in `localStorage` (stale-while-revalidate) with the static fallback.

### 5.2 Decisions
1. **Phones (< 768px): no widgets chrome.** `hideChrome` below `md`: the bottom tab bar, the screens' own headers and Settings (account, Sign out) stay as they are; no header, no drawer, no switcher. Reason: the product rule is two taps to any list and minimal chrome, Settings already carries account and sign-out, a header costs height plus the top safe area for nothing. If `ui-designer` (F1) wants a slim header, the fallback is the shell with `nav` and `appsUrl` omitted (no package change).
Later item: a redesign of the phone chrome may follow after the first deploy; today phones have no header, and it is not part of this phase.
2. **Wide (>= md):** widgets `AppShell` replaces RWX's own sidebar. Nav tree: Media (Books, Movies), Reminders (Subscriptions, Licenses), Settings; `onNavigate` maps to the existing hash routes (`#/books`, `#/reminders/licenses`) with `preventDefault`; `activeNavId` from the current tab and segment; icons through `NavItem.icon`; labels from the existing i18n keys. Page-level top bars of the lists (title, Add, search, filters) are page content, not shell, and stay.
3. `user` from `/me` (`displayName`, `avatarUrl`); `onLogout` = the 3.1 flow; `profileLinks` none. `appsUrl` from `GET /portal` (switcher omitted while it is null or loading), `appsFallback = [{id:'rwx', name:'RWX', url: origin + '/'}]`, `currentAppId="rwx"`, `labels = labelsByLocale[locale]` (en, ru, uk; same locale as the app).
4. **Settings keeps its own controls.** Language, timezone, sources and account data stay RWX components (already styled to the design system, wired to `/settings`); `LanguageSelect` and `SettingsPanel` are not adopted (no user benefit, churn). The draft's C3 is dropped.
5. **Service worker: no change.** The draft's "cache apps.json network-first in the worker" is dropped: the Phase 5 rule forbids caching other cross-origin requests, and the component's own `localStorage` cache plus the fallback already cover offline and first load. The callback and login start are already outside the worker's reach (`/api/`, `/oauth2/`).
6. **Signed-out screen.** `LoginPage` keeps its structure (decorative sidebar from `md`, offline state, redirecting state, error box); the GitHub mark and "Sign in with GitHub" become a neutral "Sign in" (en, ru, uk) navigating to `/oauth2/authorization/idp`. The decorative sidebar must keep the width of the widgets sidebar (14rem, same) so nothing jumps after sign-in.
7. **Package consumption.** Exact version pin; `.npmrc` in `frontend/` gets the scope registry line without a token (`${NODE_AUTH_TOKEN}`); the Docker build takes the token as a BuildKit secret (`--mount=type=secret`), CI passes `secrets.GITHUB_TOKEN` (read:packages works for a package in the same owner when the repository is granted access) or a PAT; the token never reaches an image layer. Until A1 the dependency is a `file:` tarball (`npm pack` of `ui-widgets`) on a branch only; the tarball is not committed.
8. **Playwright is not in the tree** (the draft assumed it; the offline suite arrives in Phase 11). Tests are Vitest component tests (mapping, route sync, logout navigation, `hideChrome` below `md` via the existing `useWide`) plus the `ux-reviewer` pass; no new test framework in this phase.

### 5.3 Risks of the shell swap
- Scroll model and sticky table headers (desktop.md section 3): the widgets frame scrolls the page; RWX tables stick under the top. `ui-designer` decides whether the table header sticks below the widgets header (`top: var(--pw-header-h)`) or the main area becomes an inner scroller; a package variant is a last resort, never a fork.
- Fixed elements assuming the sidebar is the only offset (`Toast`, list FAB, `docs/TODO.md` Phase 5 note): re-check.
- ru and uk labels in the header and profile menu at 768px.
- iOS: sign-in now leaves the app origin for the IdP origin and returns (as GitHub did before); the installed-PWA return check stays on the post-deploy list.

### 5.4 CSP and PWA
Phase 5's CSP sets only image sources. Add the origin of `rwx.portal.apps-url` to `img-src` when set (icons of other apps live next to `apps.json`: A2 requires that, so one origin covers them). `connect-src` is not set, so the cross-origin `apps.json` fetch is not blocked today; Phase 9's full CSP must add that origin to `connect-src` (noted in its TODO). The widgets' CSS needs no `style-src` exception beyond what the built stylesheet already needs.

## 6. Deploy (capability `platform`)

### 6.1 Chart on `portal-lib`
`deploy/chart` keeps its place in the RWX repo (the image, chart and runbook are released together) and depends on `portal-lib`. A repo-relative `file://` path cannot reach the portal repo, so:
- Target: `oci://ghcr.io/davydov-vyacheslav/charts` (A5: the portal publishes `portal-lib`, public). Until then the devops task builds a local `charts/portal-lib-0.1.0.tgz` from a sibling portal checkout with `helm package` (git-ignored, script in `deploy/ci/`); `helm lint` and `template` work with it present.
- Layout copies `authServer/chart`: `workload.yaml` (three `include`s), `_helpers.tpl` (env, volumes, mounts), `configmap.yaml` rendering `application.yaml`.
- ConfigMap (non-secret): `spring.datasource.url` from `database.host/port/name`, `spring.config.import=configtree:/secrets/`, `rwx.auth.idp.{issuer,internal-url,client-id}`, `rwx.portal.apps-url`, `rwx.datasource.contact` (required), `management.server.port: 8081`, `logging.structured.format.console: ecs`, `server.forward-headers-strategy: framework`, Hikari pool size, `server.shutdown: graceful`. `rwx.db.schema` is not set (default `public`, see 6.2).
- Secrets as files (projected, mode 0440, names are Spring property names): Secret `rwx-db` keys `username`, `password` -> `spring.datasource.username/password`; Secret `rwx-oidc` key `client-secret` -> `rwx.auth.idp.client-secret`. Phase 9 and 10 add `rwx.crypto...` and VAPID files the same way; no secret in values, ConfigMap or env. Env: `SPRING_CONFIG_ADDITIONAL_LOCATION=file:/config/` and `JAVA_TOOL_OPTIONS` (not secret).
- Image: `ghcr.io/davydov-vyacheslav/rwx`, tag defaults to `Chart.appVersion`. CI packages the chart on a tag with `--version X.Y.Z --app-version X.Y.Z` and pushes it to the OCI registry, so one version number pins chart and image (closes O16) and the portal's production bump is a single line.
- Not covered by `portal-lib` today, hence A4 (small, generic): `probes.port` (default `http`, RWX needs 8081 for `/actuator/health/{liveness,readiness}`), extra container ports (`management`), and `strategy` (RWX wants `Recreate` while replicas are 1; the default `RollingUpdate` briefly runs two pods against one schema, tolerable until Phase 10's scheduler lock and DS-B16). Fallback if the portal declines: leave `MANAGEMENT_SERVER_PORT` unset in the cluster (health stays public on 8080, every other actuator path requires auth, platform spec already allows it), accept `RollingUpdate`. That fallback needs no portal change but drops the separate metrics port.
- `values.schema.json` is kept, trimmed: `replicaCount` max 1, required `ingress.host`, `database.*`, `auth.idp.*`, secret names. The portal chart has none; it is cheap and protects the single-replica rule.

### 6.2 Database
The database is the portal's CNPG cluster, locally (k3d) and in production alike; RWX has no database of its own anywhere. One database `rwx` and role `rwx` in the portal's `postgres` chart `databases` list (`passwordSecret: pg-rwx`, sealed in prod, generated by `up.sh` locally, prerequisite A6 for the local part), host `postgres-rw.persistence.svc.cluster.local`, namespace `rwx` labelled `portal.dev/db-access=true` (the portal Application sets it through `managedNamespaceMetadata`, as for `idp`). Backups and restores belong to the portal's CNPG cluster.

**Schema value (decision): `rwx.db.schema` is not set, the app uses `public` of database `rwx`.** Reasons: the role owns its database (the portal chart creates both), and in PostgreSQL 17 `public` belongs to `pg_database_owner`, so the role may create objects there with no grant or provisioning step; no other tenant shares the database (isolation is per database and role, enforced by CNPG and the NetworkPolicy), so a non-public schema would add a provisioning step and a `search_path` setting and protect nothing; the same value works in every environment (k3d, prod) with no per-environment difference; and Flyway's history table lands in the same schema without extra configuration. The alternative `rwx` (a schema inside database `rwx`) was rejected for exactly those costs. `rwx.db.schema` and `SchemaIsolationTests` stay (owner decision): the property is a supported setting whose default is `public`, and the test keeps proving, on Testcontainers with a restricted role, that the app works in a non-public schema when an operator sets it. No deployment sets it.

Tests are unchanged: they use Testcontainers (real Postgres), never the k3d database and never mocks; the portal's CNPG is for running the app by hand only.

### 6.3 What leaves the RWX chart and docs (confirmed by the owner for Postgres; the rest recommended)
| Item | Disposition |
|---|---|
| `postgres.yaml`, `postgres-configmap.yaml`, `postgres-secrets.yaml` | delete |
| `backup-cronjob.yaml`, `backup.*` values, S3 secrets | delete |
| `postgresql.mode`, `db.existingSecret` jdbc-url/`migration-*` keys, `db.schema` value | delete (Secret has `username`/`password` only; URL in values) |
| `secret.yaml` (`secrets.create`, `secrets.ci`) | delete (CI renders with dummy existing-secret names) |
| `deployment.yaml`, `service.yaml`, `ingress.yaml` | replaced by `portal-lib` includes; `Recreate` through A4 |
| `networkpolicy.yaml` | keep one policy, app only: 8080 from the ingress controller namespace (values), nothing for Postgres (the portal's `postgres` chart owns its own policy); recommend the portal later adds a default policy |
| `servicemonitor.yaml`, `dashboard.yaml`, `dashboards/rwx.json`, `observability.*` values | delete: the portal has no monitoring stack and nothing consumes them; the app keeps emitting (management port, ECS logs, `info`) |
| `values.schema.json` | trim (6.1) |
| `ci/values-kind.yaml`, `deploy/ci/chart-smoke.sh` (kind, MinIO, backup, restore regression, both modes) | delete; `ci/values-ci.yaml` with dummy values for static checks |
| `deploy/ci/chart-static.sh` | rewrite: `helm lint`, `template`, kubeconform, schema rejection of `replicaCount=2` and missing required values |
| CI `chart` job (kind, `helm/kind-action`) | replace by the static job; keep `changes` path filter (add `frontend/**`, closes O17 items that still apply) |
| `docs/runbooks/db-restore.md`, `external-postgres.md`, `deploy.md` sections 4, 7-11, 17, 19 | delete or rewrite (`deploy.md` becomes "deploy through the portal"); the restore runbook becomes a pointer to the portal's CNPG restore; `observability.md` keeps only what the app emits |
| `docs/infra-contract.md` | v2 (6.5) |
| compose (`deploy/docker/docker-compose.yml`, `docker-compose.ghcr.yml`) | delete both (6.4) |
| `deploy/Dockerfile` | keep; add the npm token secret mount (5.2 item 7) |

Kept from Phase 6: image (uid 10001, OCI labels, version args), `version.sh` and its test, management port, ECS logs, `info`, graceful shutdown, version line in Settings.

### 6.4 Local development without compose
**Decision: docker compose is deleted entirely** (`deploy/docker/docker-compose.yml` and `docker-compose.ghcr.yml`). With the `postgres` service gone the `app` service alone cannot start (no database) and cannot reach the IdP from a plain container (2.3), so it would be dead configuration. The `Dockerfile` stays (the CI image job, the chart and the optional in-k3d install use it). `docker-compose.ghcr.yml` existed to run the published image next to the compose Postgres; the published image is now exercised through the chart in k3d, so it goes too. `deploy/local/dev-seed.sql` stays (applied with `psql` through the port-forward or `kubectl exec`). `.env.example` loses the Postgres and GitHub variables and keeps only what `bootRun` needs.

Documented path in `docs/dev-notes.md` (the only one):
1. `proj-javanix-portal/infrastructure/local/up.sh` brings up k3d, the IdP and the shared CNPG cluster. It needs a GitHub OAuth App owned by the IdP in the git-ignored `local/.env`; Docker, k3d, kubectl, helm.
2. Portal-side local entries for RWX (prerequisites A3 local and A6): client `rwx` with two redirect URIs, database `rwx` with role `rwx` and Secret `pg-rwx`.
3. `deploy/local/db-forward.sh` (RWX repo, new, part of DV3): runs `kubectl -n persistence port-forward svc/postgres-rw 5432:5432` in a reconnect loop, bound to `127.0.0.1`, and prints the `SPRING_DATASOURCE_*` exports read from `pg-rwx` (`kubectl -n persistence get secret pg-rwx -o jsonpath=...`). It is a foreground script the developer leaves running in one terminal.
4. `RWX_AUTH_ISSUER=http://localhost:9000 RWX_AUTH_CLIENT_SECRET=... RWX_DATASOURCE_CONTACT=... SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/rwx ./gradlew bootRun` (frontend built or served as before); sign in at `http://localhost:8080`.
5. Full-chart check inside k3d: `helm upgrade --install` of `deploy/chart` with `values-local.yaml` (host `rwx.localhost`, image pushed to `localhost:5001`, database host `postgres-rw.persistence.svc.cluster.local`), the same `helm upgrade --install` production uses (DV6).

**How the host reaches the CNPG database (decision): `kubectl port-forward`, not a NodePort or hostPort.**
| Option | Verdict |
|---|---|
| Port-forward script in the RWX repo | chosen: no portal change, no cluster re-creation, bypasses NetworkPolicy (it goes through the API server and kubelet), nothing is exposed on the host unless the script runs, bound to `127.0.0.1`; costs: a terminal that must stay open, drops when the Postgres pod restarts (reconnect loop) |
| NodePort or LoadBalancer Service on `postgres-rw` plus a k3d `ports` mapping | rejected: needs a change to the portal's `postgres` chart (it has no service-exposure knob) and to `k3d-config.yaml` (cluster re-creation), publishes the database on the host permanently, and the NetworkPolicy would need a rule for host traffic |
| k3d `hostPort` on the CNPG pod | rejected: pods are not addressable that way in k3s, CNPG pod names change |

**How database `rwx` and its role/secret get created locally (A6).** In the portal repo: (a) `envs/local` values for the `postgres` Application get a `databases` entry `{name: rwx, passwordSecret: pg-rwx}` (the chart creates the role and the database it owns, see `charts/postgres/values.yaml`); (b) `up.sh` calls the existing `ensure_db_secret rwx pg-rwx rwx rwx-db` once next to the `idp` call, which creates the role secret `pg-rwx` in namespace `persistence` with a generated password and the matching `rwx-db` Secret in namespace `rwx` (keys `username`, `password`) for the in-cluster install; (c) the namespace `rwx` with label `portal.dev/db-access=true` is created by the local Application or by `up.sh`. The developer then reads the password from `pg-rwx` (the port-forward script does it). `up.sh` is idempotent, so re-running it on an existing cluster adds the entry. Recreating the local database after the V001 edit: stop the app, `DROP DATABASE rwx` and `CREATE DATABASE rwx OWNER rwx` through `kubectl -n persistence exec postgres-1 -- psql -U postgres` (the dev notes carry the two commands; the role and its secret survive). Until A6 exists, a developer can create the role and database by hand with `kubectl -n persistence exec postgres-1 -- psql`; that stopgap is in the dev notes but not the supported path.

In-k3d install: the IdP issuer is `http://localhost:9000` for the browser, and pods reach the IdP through `internal-url` = the in-cluster IdP service (browser-facing and server-facing URLs differ exactly as 2.3 prescribes); the second redirect URI `http://rwx.localhost:9000/api/v1/auth/oidc/callback` serves this install. A dev database from before the change must be recreated (V001 edit, F2); `dev-seed.sql` selects the newest user through `credentials` of type `oidc`.

### 6.5 `docs/infra-contract.md` v2 (breaking, announced here)
Sections change as follows: 1 ownership (platform owns Postgres, backups, Sealed Secrets, namespace and label; no S3 bucket in the contract); 2 Database (per-app database and role in the platform's cluster, Secret `rwx-db` keys `username` and `password`, JDBC host/port/name are values, schema `public`, connection rules kept, backups removed, restricted-role SQL removed); 3 Application secrets (`rwx-oidc`, files named after Spring properties, reserved Phase 9 and 10 names; no GitHub keys); new section "IdP client contract" (2.1 and 2.2 above) and "`apps.json` contract" (public URL, CORS `*`, icons on the same origin); 4 Ingress (values; HTTPS terminated by the platform, forwarded headers; the HTTP-to-HTTPS redirect is the platform's, needed because the OIDC `redirect_uri` derives from the forwarded scheme); 5 pod and ports (probes through A4 or the fallback); 6 observability emitted (ServiceMonitor and dashboard rows removed); 7 image and chart (OCI chart and image share the tag); 8 labels (portal-lib labels replace the old set); 9 constraints (replicas 1 until DS-B16 and the Phase 10 lock; append-only migrations from the first deploy; Postgres major upgrades are the portal's); 10 extraction note replaced by "this repo is a consumer of the portal".

## 7. Test strategy
- Backend (Testcontainers Postgres as today): `OidcStub` replaces `GithubStub` on the same JDK `HttpServer` pattern: serves `/oauth2/token` and `/oauth2/jwks`, signs ID tokens with a test RSA key (Nimbus is on the classpath through Spring Security), takes `state` and `nonce` from the authorization redirect the test performs first, enforces client secret, one-time code and PKCE verifier, and can serve `iss` mismatch, bad signature, missing `sub`, missing `preferred_username`, token endpoint failure, and an end-session endpoint. Scenarios: first login creates user, credential and `UserCreatedEvent`; second login same user; renamed profile updates credential data; disabled user denied; any failure is the generic `/login?error` and a signed-in session survives a forged callback; sign-up locale from Accept-Language; startup with the IdP unreachable still succeeds (no discovery); blank `rwx.auth.idp.*` fails startup; logout returns the end-session URL with hint and post-logout URI and the old session stops authenticating; logout without session returns `/`; no ID token, access token or client secret in logs. `TestUsers` creates an `oidc` credential and a real session, unchanged otherwise. Isolation tests are untouched.
- ArchUnit and Modulith: the removed `identity.internal.github` package disappears from frozen baselines (they only shrink: regenerate and confirm the diff is deletions only); the new `identity.internal.oidc` sub-package depends only on `identity` internals and `common`; `PortalController` lives in `identity.internal.web`; `PlatformTests.modulesAreWellFormed` and `PackageStructureTests` must stay green with no new baseline entries. `GET /portal` reads a `@ConfigurationProperties` record; no other module reads it.
- Frontend: Vitest as in 5.2 item 8. Existing tests that mention GitHub (`App.test.tsx`, `LoginPage.test.tsx`, `SettingsScreen.test.tsx`, `AccountData.test.tsx`, `pwa/routes.test.ts`) are updated, not deleted.
- Backend tests never use the k3d or CNPG database: Testcontainers Postgres stays the only test database (real Postgres, no mocks), so the suite needs Docker only and no portal.
- Chart: static CI (lint, render, kubeconform, schema). Runtime proof is E1 on k3d, run by the owner.
- Platform tests: `PlatformTests` updated for the CSP origin and `/oauth2/authorization/idp` 302.

## 8. Risks
| Risk | Mitigation |
|---|---|
| Portal modules unfinished (package, signing key, client, `envs/prod`, ansible) | tasks flagged per prerequisite; backend, chart and docs proceed against stubs and the sibling checkout |
| Logout hint lifetime and IdP session (3.1) | A2 requirement, E1 gate |
| Eager discovery and public/internal URL mismatch | no discovery (2.3) |
| Widgets scroll model vs RWX tables (5.3) | F1 design decision before F3 |
| Two repos, one chart dependency | interim tarball, then OCI (A5) |
| IdP down | sign-in blocked, RWX restarts and live sessions unaffected (no startup coupling) |
| IdP signing key lost or rotated | RWX only validates at login; sessions survive |
| iOS installed PWA leaves origin for the IdP | existing post-deploy check, now two hops |
| V001 edit wipes local DBs | `DROP DATABASE rwx` recreate steps in the dev notes |
| Local database needs the portal (no standalone Postgres any more) | A6; the port-forward script; Testcontainers keeps the tests portal-free; hand-created database as a documented stopgap |

## 9. Coordination with later phases
- Phase 8 (Polish): the `data-theme` rewrite in `theme.css` is safe for the widgets (their stylesheet keys on `prefers-color-scheme` and tolerates an unused `data-theme`); keep token names. The README rewrite describes the portal. `docs/TODO.md` Phase 8 prototype item unchanged.
- Phase 9 (Security): full CSP adds the apps.json origin to `connect-src` and the portal origin to `img-src` (already in this change); `crypto-keys` arrives as a file `rwx.crypto.*` through the same configtree mount; scans join the CI jobs of this phase; the ID token kept in the session store joins the data inventory; the TODO line about a fail-fast test for GitHub credentials is replaced by B1's test; the local secret handling (`.env`, port-forward script output) covers `RWX_AUTH_CLIENT_SECRET` and the database password.
- First deploy: needs A5 (`envs/prod`, ansible, sealed secrets, DNS, certificate issuer) and the A2 production items; V001 is frozen only then.
- Phase 10 (Push): VAPID keys as mounted files; the scheduler lock is required before replicas above 1 and before relying on `RollingUpdate` (A4 `strategy`); worker unaffected.
- Phase 11 (Offline sync): the per-user Dexie database name `rwx-<userId>` uses the RWX user id, not the IdP `sub`; logout by full navigation must close it (the new logout flow reloads the page, which releases the handle); an expired IdP session never affects the offline queue, only the RWX session does.
