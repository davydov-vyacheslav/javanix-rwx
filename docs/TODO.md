# TODO

Open items collected from `docs/`. Per-task checklists stay in `docs/openspec/changes/<id>/tasks.md`; this file lists what is undecided or waiting. Delete a line when it is done.

Sources of truth: `backend/.../db/migration/V001__initial_schema.sql` for the schema, `api/openapi.yaml` for the contract. Specs and change docs follow them.

## Owner decisions and checks (open now)

- Browser check of the change `security-hardening` (full Content-Security-Policy, Referrer-Policy): sign in and out, the lists, the service worker (install, offline, covers served from its cache after a first online load: the cover hosts must be in `connect-src` as well as `img-src`, a service worker `fetch()` is checked against `connect-src`), the app switcher, the avatar. A violation shows in the browser console as "Refused to ...".
- Frontend messages for the new problem codes `limit_reached` (422 on create, a per-user bound) and `payload_too_large` (413): the SPA treats an unknown code generically for now; translated texts en, ru, uk belong to a frontend change. Bounds: `rwx.limits.max-books` and `max-movies` 2000, `max-subscriptions` and `max-licenses` 500, `max-body-bytes` 1 MiB (properties, see `application.yaml`).
- Proxy-level rate limits for the API are platform work (portal TODO); the application has no rate limit of its own for the lists.
- Live TMDb check with a real key entered in Settings > Sources (search, movie, tv). Not confirmed by the owner yet.

## Phase 5 leftovers (PWA and desktop)

- Fixed-position toast (`components/Toast.tsx`) and the list FAB (`ListScreen.tsx`) assume the sidebar is the only offset on wide screens; recheck if another fixed element is added (e.g. a reminders banner).

## Phase 6 (Ops / CI), re-targeted by Phase 7 (`docs/openspec/changes/portal-integration/`)

Tasks O1-O14 of `docs/openspec/changes/ops-helm-chart/` are implemented (2026-11-21). Phase 7 (AR1, 2026-12-02) supersedes the self-hosted deploy path: the cluster, CNPG database, backups, ingress/TLS and the platform install belong to the portal repo, RWX ships a chart on `portal-lib` (DV1) and signs in through the portal IdP. The VPS-install rehearsal of `deploy.md` section 19 is not run as written. `ops-helm-chart` is NOT archived yet: it is archived as partly superseded after DV1-DV4 are merged (AR1 archive step: fold the surviving platform requirements into `specs/platform`, drop "Deployment packaging", record the disposition at the top of its `proposal.md`, move O15 to a trigger entry below).

Owner actions, in order:

- Push to `main` once, then set the GHCR package `rwx` to public (a new package is private even in a public repository), or the cluster pull fails with `ImagePullBackOff`. Still needed under Phase 7. DV7 adds a second package to make public: the OCI Helm chart.
- Push the first tag `v0.1.0` and check that the image carries `0.1.0` (Settings line and `/actuator/info`; exit criterion 4). Unchanged; DV7 also publishes the chart at that version for the install.
- Rehearsal: replaced by E1 on the portal k3d (DV6 checklist: sign in, new user defaults, logout ends both sessions, IdP killed and RWX restarted, stale-hint logout), then the first deploy through the portal (A5, then the Helm install, `docs/runbooks/deploy.md`). Append the first cluster entry (browser sign-in, row 26) to "Verified restore record" in `docs/runbooks/db-restore.md` only if the portal's CNPG restore procedure keeps that checklist (DV4).

Open items from the build:

- O16, chart version stamping: closed by DV7 (CI `helm package --version X.Y.Z --app-version X.Y.Z` and `helm push` on tags). Delete when DV7 merges.
- HTTP to HTTPS redirect: now a portal item (its ingress controller and entrypoints); RWX needs only a correct `X-Forwarded-Proto`, since plain HTTP gives a wrong OIDC `redirect_uri`. Check it in E1/first deploy, fix it in the portal repo.
- Infrastructure diagram: owned by the portal repo (whole cluster, every project's namespace; RWX appears as namespace `rwx` with the app Deployment, the portal-lib Service and Ingress, its NetworkPolicy and the `rwx-db` / `rwx-oidc` Secrets). Keep `docs/infra-contract.md` v2 (DV4) as the interface it draws; no diagram is kept in this repo. Hand the request over to the portal repo.
- Rate limiter in `datasource` is in-memory (single replica; the chart caps replicas at 1). DS-B16 (Bucket4j with its JDBC backend) is task O15 of `ops-helm-chart`, BLOCKED on the owner's approval of the dependency and of the token-bucket semantics (design section 13); recommended trigger: before replicas above 1, together with the Phase 10 scheduler lock. After the archive of `ops-helm-chart` this line is the only record of O15.
- Generate the current data model at build time from a running PostgreSQL (schema dump or SchemaSpy in CI).
- `refs/shelf/{full,cut,pre-cleanup}` and `.git/shelf-media-sync.patch` are local-only (no remote has them) and are the reuse source for Phases 4-6 (reminders/subscriptions/licenses, sync, push): do not gc; push them to a remote or archive the patch somewhere durable before a clone or machine change (do this before Phase 4 if the machine may change earlier).
- `RWX_DATASOURCE_CONTACT` (properties `rwx.datasource.*`) is required in every profile including `dev` (`NotBlank`, fail-fast like the OIDC settings): revisit if it gets in the way of plain `bootRun`.

## Phase 8 (Polish)

- Remove the HTML prototypes (owner decision 2026-11-21: old and unneeded; a proper prototyping mechanism may replace them later). Delete `docs/design/prototypes/` (`app.html`, `index.html`, `settings-desktop.html`), the `[data-theme='dark']` block and the "also linked by app.html" comment in `frontend/src/theme.css` (`:root:not([data-theme='light'])` at line 29 also keys on `data-theme`: rewrite it as a plain `prefers-color-scheme` rule), and fix every reference (`docs/design/design-system.md`, `docs/design/desktop.md`, `docs/design/README.md`, `README.md`). Reminders and the install walkthrough are built, so the prototypes no longer lead; the notification states of Phase 10 get designed fresh. Do it in Phase 8, or earlier with the README rewrite.
- Write a presentable main `README.md` (owner request 2026-11-21): what RWX is (product idea, screenshots of the finished UI), feature list, stack, architecture overview, quick start, link to `docs/dev-notes.md` and `docs/ROADMAP.md`. The current one is a developer cheat sheet.
- Decide: enforce Prettier repo-wide or not. `npm run format:check` flags `src/i18n/{en,ru,uk}.ts` and CI does not run it; enforcing means formatting those three files and adding the step to `.github/workflows/ci.yml`.
- TMDb test fixtures are synthetic (hand-written from the public API v3 docs, `backend/src/test/resources/providers/tmdb/synthetic/`): replace them with recorded real responses once a key is available. Open Library fixtures are recorded from the real API.
- Server 400 field messages are shown in English in the reminders sheet: the contract has no localizable code per violation (`Problem` field errors carry only `message`). Add a code (or a code-to-text map) to the contract to localize them.
- `MAX_EXPIRY` (2999-12-31) and `MAX_CUSTOM_DAYS` (36500) in `features/reminders/ReminderSheet.tsx` mirror the contract and V001 bounds by hand: derive them from the generated client or add a test that compares them to `openapi.yaml`.
- `minProperties: 1` is still in the contract for `UpdateSettingsRequest` (the generator does not enforce it; `SettingsService` checks it by hand). The media and reminders update schemas have none: an empty PATCH is a 200 no-op there. Either drop it from settings too or enforce it everywhere.
- `SearchQuery` / `SourceUrlQuery` in the contract carry no `minLength`/`maxLength` (the server checks 3 to 200 code points and the URL length): if limits are ever put into the contract, the shared problem advice (`javanix-common-web`) already maps `ConstraintViolationException` and the method-validation failures to the 400 `validation` shape.
- The card's open area intentionally has no focus indicator (owner decision): revisit only if keyboard accessibility becomes a requirement.
- Frontend cleanup, low priority: `Avatar` (`features/settings/AccountSection.tsx`) is exported but used only in its file, `SourceRef` (`features/settings/useDataSources.ts`) and `ApiClientOptions` (`api/client.ts`) are exported but used only in their files: drop the `export`; `features/media/AddSheet.tsx` is 467 lines: split if it grows.
- `docs/dev-notes.md` still says Settings is "the only signed-in screen until Phase 3" (Smoke checks) and has no media smoke checks: refresh it with the Phase 3 manual checks.

## Phase 9 (Security and compliance)

- Security checks (owner request 2026-11-21), see ROADMAP phase 9: CodeQL or Semgrep in CI, dependency audit (npm, Gradle, Dependabot), Trivy image scan, secret scanning, OWASP Top 10 review, ZAP baseline scan, headers and CSP, isolation tests as an authorization review.
- The license key is plaintext until the Security phase (ROADMAP phase 9): DB column, API, TanStack cache, IndexedDB (offline sync phase 11) and the export file.
- Key storage and encryption: data source API keys stay in `user_source_keys.api_key` as is (no encryption, no `user_secrets`, no key status; `datasource` spec and design agree, the old contradiction is gone). Rethink after seeing how it behaves: AES-GCM with versioned keys (a key version column would be a new migration after the first deploy). Never log keys either way. The license key is returned to its owner and stored in plaintext until the Security phase 9 (reminders spec).
- The explicit `CookieSerializer` is now the shared library's (`javanix-common-identity`; its notes say Boot applies `server.servlet.session.cookie.*` only through an embedded server, so the library sets the cookie explicitly): any change belongs to the library.

## After the first deploy (iPhone and device checks)

- iPhone checks of the media screens (installed PWA and Safari): safe-area at the bottom tab bar and the sticky search row in standalone mode; keyboard in the add sheet (`visualViewport`); swipe-to-delete and the snap-back after Cancel; focus and VoiceOver across nested sheets (`inert`); the 44px hit area of the inline Settings link; the 300 ms tap guard on a real network.
- Account data export download (`<a download>` of the JSON blob) on an iPhone, installed PWA and Safari: it may open a share/preview sheet instead of saving (from `settings-screen`).
- iPhone checks of the reminders screens, after the first deploy (owner decision 2026-11-20; installed PWA and Safari): add/edit sheet with the keyboard (`visualViewport`); the native date wheel; swipe-to-delete combined with the card tap; safe areas (tab bar, FAB, sheets); 320 px wide layouts (ru/uk labels, segments, card); contrast of the selected segment in dark mode (`segment-on`).
- iPhone checks of the installed PWA, after the first deploy (owner decision 2026-11-20): OAuth redirect return, safe-area gutters, dark mode, ru/uk locale, offline "Can't reach the server" state (see `docs/dev-notes.md`).
- Install walkthrough strings (`install.step2`, `install.step3`, `install.row.ios` in `frontend/src/i18n/{en,ru,uk}.ts`): copy the iOS menu names (Share, "Add to Home Screen", "Add") from a real iPhone in each language; they follow the standard iOS wording but are unverified. Check also that the Chrome/Edge iOS flow matches.
- The checklist of ten iPhone checks lives in `docs/openspec/changes/archive/pwa-install/design.md` section 10 (task F6 copies it to `docs/dev-notes.md`); OAuth inside the installed PWA is the riskiest one.

## Phase 10 (Push)

- Before reminders push, write the push mechanism analysis as a design under `docs/openspec/changes/`: Web Push with VAPID from the server (Java library choice); how due notifications are found and fired (per-minute poll on `notified_at` vs a DB-backed job scheduler with a lock for more than one replica vs a transactional outbox with retries); delivery guarantees and idempotency across restarts and late firing; retry/backoff and removal of dead subscriptions (404/410); timezone handling (09:00 local, `UserTimezoneChanged` rescheduling); iOS constraints (installed PWA only, 16.4+, no action buttons, evictable subscriptions); VAPID key storage and rotation; whether a server-side outbox table is needed at all. `ROADMAP.md` already decides: no fallback channel and a single one-time hint if notifications are off.
- Re-add the `push_subscriptions` table (removed from V001 because nothing uses it; after the first deploy V001 is frozen, so it is a new migration): `id uuid pk`, `user_id` FK to `users` ON DELETE CASCADE, `endpoint text` unique, `p256dh`, `auth`, `created_at`, index on `user_id`.
- Implement push subscriptions fully: `PushSubscriptionEntity`/repository in the push module, `POST/DELETE /push-subscriptions`, VAPID key endpoint, and the rule from `docs/openspec/changes/push-notifications/`: disabling push in Settings (`PATCH /settings pushNotificationsEnabled=false`, the flag and its column are added in the same phase) deletes all of the user's subscriptions in the same request (the push module listens to an identity event or exposes a published API; identity has no push code now, the table cascades with the user).
- Add a push row to the account-deletion cascade test when Phase 10 adds `push_subscriptions` (media rows are covered).

## Phase 11 (Offline sync, after the first deploy)

- Re-check against the Phase 3 and 4 code and specs before starting `offline-sync` (the change was written for the old phase 5; `notifyAt` is not stored, delete is confirm-and-wait, V001 is frozen so `change_seq` and `applied_mutations` need a new migration): the offline/sync states in `docs/design/design-system.md` and `docs/design/INTERACTIONS.md`, the `offline-sync` and `platform` specs and `docs/openspec/changes/offline-sync/` (e.g. the Phase 3 error model without `unsupported_source`, source name fields, Undo-through-outbox wording while Phase 3 delete is confirm-and-wait). Owner OK.
- Service worker: Phase 5 ships a minimal one (app shell and images); this phase adds the data side.
- Light theme pass (owner decision 2026-11-21, moved here from Phase 5): look at the whole UI in light theme in a real browser (768, 1024, 1440; en, ru, uk); only dark was checked so far.

## Phase 12 (Later / parked)

- The default data source control in Settings > Sources is built but stays invisible while each type has a single registered source (`SourcesSection`, `items.length >= 2`); revisit when a second source is added.
- Extra data sources (Goodreads, OMDb were rejected earlier).
- Revisit one Gradle project vs sub-projects only if build time hurts.
