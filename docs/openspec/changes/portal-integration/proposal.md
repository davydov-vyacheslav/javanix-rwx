# Change: portal-integration

> Update 2026-12-02 (owner decision): the portal dropped Argo CD (one node, one environment, one operator). RWX is installed with plain `helm upgrade --install` from the OCI chart, pinned by version; who runs it in production (owner, CI or ansible) is open. Wherever this change says Argo CD, Application or GitOps, read that. Reasons and the criteria for bringing it back: the portal's `docs/runbooks/infrastructure.md`.

Status: designed 2026-12-02 (architect review of the draft), owner decisions final, nothing implemented. Phase 7. Files: `design.md`, `tasks.md`, `specs/{identity,platform,app-shell,settings}/spec.md`. The OpenAPI delta is described in `design.md` section 4; `api/openapi.yaml` is edited by the implementation tasks.

## Owner decisions of 2026-12-02 (final)
1. Phase 7 "Portal integration"; later phases shift by one (Polish 8, Security 9, Push 10, Offline sync 11, Later 12).
2. RWX does not go to production before the portal: the first deploy happens on the portal, RWX never runs on its own embedded Postgres in prod.
3. Auth is IdP-only: no `github` mode, no GitHub code or settings in RWX, no `rwx.auth.mode` switch, `credentials.type = oidc`, no link by `github_id` (no production users exist).
4. The chart is rebuilt on `portal-lib` like `authServer/chart`; embedded Postgres, the `pg_dump` CronJob and `postgresql.mode` are deleted (confirmed). The portal's CNPG cluster owns the database and its backups.
5. Local development uses the portal's k3d environment (`infrastructure/local/up.sh`) as the one documented IdP path.
6. Phones keep the bottom tab bar and show no app switcher.
7. The shared package is `@davydov-vyacheslav/widgets` from GitHub Packages (owner `davydov-vyacheslav`); a private registry may follow.
8. `proj-skill` migrates later; RWX is the first consumer and `proj-skill` is not touched.

## Owner answers of 2026-12-02 (second round, final unless marked)
9. No dedicated RWX Postgres in docker compose: the database is the portal's CNPG cluster, locally in k3d exactly as in production. The `postgres` compose service and `docker compose up -d postgres` are gone; the whole compose setup is deleted (decision in `design.md` 6.4: an `app`-only compose is pointless). The one local path: the portal k3d provides IdP and database, RWX runs by `bootRun` on the host (database through a port-forward) or inside k3d. Tests keep Testcontainers (real Postgres). New prerequisite A6.
10. Callback path `/api/v1/auth/oidc/callback` confirmed.
11. Phones: no header at all. A redesign of the phone chrome may come later (task F1 lists it as a later item).
12. `rwx.db.schema` and `SchemaIsolationTests` stay; for the shared CNPG database the value is `public` (design 6.2).
13. Logout: the IdP must end its session and tolerate a stale `id_token_hint`, before the first deploy (A2 requirement).
14. Not answered by the owner, working assumptions (assumed, owner to confirm): production bump is a manual one-line edit in the portal repo first; the ServiceMonitor, dashboard and Postgres network rules are deleted with the Postgres pieces.
15. Question 3 (`GET /api/v1/portal`) is still open: the owner asked why it is needed; the rationale and alternatives are in `design.md` 4.1.

## Why
The owner's shared portal project (`/Users/davs/dev/temp/proj-javanix-portal`) provides k3s, Sealed Secrets, one CloudNativePG cluster (one database and role per app, own backups), the `portal-lib` chart, an OIDC identity provider (Spring Authorization Server, GitHub as the only upstream, `sub` = internal user UUID) and the `ui-widgets` package (header, app switcher, profile menu, side navigation). A shared IdP and a shared Postgres are cheaper on one 12 GB node than N copies, and the GitHub hop and the shell are written once. RWX becomes the first consumer. Doing it before the first deploy avoids a V002 for the credential type.

## What changes
- **Identity** (spec delta `identity`): RWX is an OIDC client of the IdP (confidential, code flow with PKCE, scopes `openid profile`, no refresh token, no discovery at startup, public and internal IdP URLs). Credential type `oidc` (`external_id` = `sub`). Claims RWX needs from the IdP: `sub`, `preferred_username`, `name`, `picture`. Logout becomes RP-initiated: `POST /auth/logout` returns the IdP end-session URL, the ID token is the only IdP token kept in the session. The callback is `/api/v1/auth/oidc/callback`.
- **Contract** (`design.md` section 4): GitHub callback path replaced, logout response `LogoutResult`, `Me` text, new `GET /api/v1/portal` (runtime `appsUrl`; still an open question, `design.md` 4.1).
- **App shell** (new capability `app-shell`): the widgets shell from `md` up (header, switcher, profile menu, side navigation), phones unchanged (tab bar, no header, no portal chrome; a redesign comes later), Settings keeps its own controls, the service worker is untouched and does not cache `apps.json`.
- **Platform** (spec delta `platform`): chart on `portal-lib`, secrets as files, database from the platform, chart and image share one version, the chart is installed with Helm (Argo CD dropped 2026-12-02); local development against the real IdP and the portal's CNPG database (no compose); CSP `img-src` gains the portal origin; sign-in paths in the worker rule. The Phase 6 chart parts that disappear are listed in `design.md` section 6.3.
- **Settings** (spec delta `settings`): sign-out wording only.
- **Docs**: `docs/infra-contract.md` v2, runbooks, dev notes, ROADMAP, CLAUDE.md, TODO re-targeting, archive of `ops-helm-chart` as partly superseded.

## Changes against the draft
- Callback `/api/v1/auth/oidc/callback` instead of `/login/oauth2/code/idp` (the latter collides with the SPA route `/login`; design 2.1).
- No refresh token; no OIDC discovery (design 2.3, a finding).
- No service-worker caching of `apps.json` (C5 dropped), `SettingsPanel` and `LanguageSelect` not adopted (C3 dropped), no Playwright (not in the tree; Vitest plus the UX review).
- `GET /api/v1/portal` added: one image is promoted between environments, so `appsUrl` is runtime configuration.
- New prerequisites A4 (`portal-lib` probes port and strategy) and A5 (OCI `portal-lib`, database entry, Application, sealed secrets, `envs/prod`).
- Local development is `bootRun` on the host against the k3d IdP and the k3d CNPG database (port-forward); docker compose is deleted entirely (design 2.3, 6.4). New prerequisite A6 (portal-side local database entry and secret).

## Findings that shaped the plan
1. Public issuer versus in-cluster URL: the IdP builds all endpoints from its fixed issuer, so Spring's discovery from inside a pod fails or points at an unreachable host; and Boot's `issuer-uri` discovers eagerly, coupling RWX startup to the IdP.
2. SAS logout requires `id_token_hint` and looks it up through the authorization row the IdP deletes after about a day; a 30-day RWX session can therefore end at an IdP error page, and the IdP TODO says ending the IdP session is not implemented. Prerequisite A2.
3. `portal-lib` lacks a probe port and a strategy knob; RWX's management port and `Recreate` need A4 (fallback documented).
4. The chart cannot `file://`-depend on a chart in another repo; interim tarball, then an OCI `portal-lib`.
5. A role-owned database makes the non-public schema unnecessary: `rwx.db.schema` and its test stay (owner), the shared database uses `public` (design 6.2).
6. The widgets frame scrolls the page, RWX scrolls inner containers with sticky table headers: the main shell risk, a F1 decision.
7. Roadmap decisions touched (flagged in ROADMAP already): Auth, Deploy: Compose, Deploy: k3s, Phase 6. Reasons above.

## Exit criteria
1. On the portal's local k3d (IdP and database both from the portal): RWX signs in through the IdP, a new user gets settings and default data sources, logout ends the RWX session and the IdP session, a logout after more than a day does not strand the user, RWX restarts while the IdP is down. (Owner; needs A2, A3, A5 local, A6.)
2. No GitHub OAuth code or settings remain in RWX and no authentication bypass exists (tests use the test-only principal and the stub issuer).
3. Wide screens show the widgets header, switcher (RWX and Skill Tree entries) and profile menu; phones show the tab bar only; no regression in media and reminders; `ux-reviewer` report.
4. Backend: Modulith verification, ArchUnit (baselines only shrunk), isolation tests and the new identity tests green.
5. RWX installed with `helm upgrade --install` from the OCI chart pinned by version; database on the shared CNPG; no secret in git. (Owner; needs A5 and `envs/prod`.)
6. Docs: specs folded (`identity`, `platform`, `settings`, new `app-shell`), `ops-helm-chart` archived as partly superseded, ROADMAP, CLAUDE.md, TODO and `infra-contract.md` v2 updated, change archived.

## Risks
Portal prerequisites unfinished (tasks are marked startable now or blocked); logout hint and IdP session (A2); widgets scroll model; iOS installed PWA leaving and re-entering the origin (post-deploy check); IdP downtime blocks sign-in only (no startup coupling, 30-day RWX session); lost IdP signing key does not end RWX sessions; local databases wiped by the V001 edit (database dropped and recreated through the portal, stated in the dev notes); the port-forward drops when the Postgres pod restarts (the script reconnects). Details: `design.md` section 8.

## Coordination
Phase 8: token names and the `data-theme` rewrite are safe for the widgets. Phase 9: full CSP gets `connect-src` for the `apps.json` origin; `crypto-keys` as a mounted file; scans in the new CI; the session-stored ID token enters the data inventory. Phase 10: VAPID as mounted files, scheduler lock before replicas above 1 or `RollingUpdate`. Phase 11: per-user Dexie name uses the RWX user id. Details: `design.md` section 9.

## Open questions for the owner
Closed on 2026-12-02 (kept for traceability): 1 callback path (confirmed), 2 phones (no header; redesign later), 4 `rwx.db.schema` and `SchemaIsolationTests` (kept; value `public`), 5 logout (A2 required before the first deploy), 6 compose `app` service (moot: compose deleted, decision in `design.md` 6.4).

Still open:
3. `GET /api/v1/portal` (recommended) or a nullable `appsUrl` on `Me`, or one of the alternatives in `design.md` 4.1 (build-time variable, `index.html` injection, deriving it). The owner asked why the endpoint exists; the design now states what breaks without it. Owner decides.
7. Production image or chart bump: manual one-line edit in the portal repo first, or CI with a repository token from the start. Assumed: manual first; owner to confirm.
8. Deleting the ServiceMonitor, dashboard and Postgres network rules together with the Postgres pieces (the portal has no monitoring stack and no consumer; the app keeps emitting). Assumed: delete; owner to confirm.

## Non-goals
Shared backend, shared settings, iframes or micro-frontends; bearer-token APIs or resource-server mode; a second upstream provider; per-app access control at the IdP; back-channel single logout; changing Push or Offline sync scope; a monitoring stack; touching `proj-skill`.
