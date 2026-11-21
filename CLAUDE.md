# RWX

Offline-first PWA (React) + Java 25 / Spring Boot 4 modular monolith. Rewrite of the iOS app "I Wanna RWX" (behavioural reference only: `/Users/davs/dev/xcode-ios/book_film_inbox`; no data import).

Decisions and constraints: `docs/ROADMAP.md` (do not re-litigate; if one looks wrong, say so with reasons). Product philosophy: minimal, two taps to any list, no categories/tags/ads/recommendations.

## Stack
- Backend: Java 25, Spring Boot 4, Gradle Kotlin DSL, Spring Modulith, PostgreSQL + JPA + Flyway. OpenAPI-first: `openapi.yaml` is the contract; server interfaces and TS client are generated, never hand-duplicated.
- Frontend: React + TS + Vite, Tailwind, TanStack Query; Workbox arrives in the PWA phase 5, Dexie (IndexedDB) in the offline sync phase 10 after the first deploy (no Dexie in the tree before). Built to static assets served by the Spring jar (one image).
- Auth: GitHub OAuth only (GitHub offers passkeys itself; no passkeys in RWX). Credentials stay a separate per-credential table. Secrets in DB: license keys are plaintext in a `license_key` column until the Security phase (roadmap phase 8, before the first deploy; owner decision 2026-11-20), then AES-GCM with a versioned key; data source API keys (TMDb) stored as is for now (owner decision, `docs/TODO.md`), write-only, never returned or logged.
- Deploy: Docker Compose = local only (no proxy/TLS). Production: one cluster-agnostic Helm chart (`deploy/helm/rwx`) on k3s on a single OVH VPS-3 (x86, one amd64 image, no HA, downtime on reboot accepted); ingress class, ClusterIssuer and storage class are values, kind only for CI chart tests. `postgresql.mode = embedded` (StatefulSet, daily `pg_dump` to S3-compatible storage) or `external` (own non-public schema, no superuser). The app only emits observability (management port, JSON logs, optional OTLP); no monitoring stack in the chart. Contract with the platform: `docs/infra-contract.md`; design: `docs/openspec/changes/ops-helm-chart/`.
- Offline: server authoritative, IndexedDB = cache + mutation outbox, idempotent writes with client UUIDs, LWW per record by version. iOS PWA: no Background Sync, evictable storage, Web Push only when installed (16.4+).

## OpenSpec workflow
Specs live in `docs/openspec/` (CLI is not installed; Node here is too old, files are maintained by hand in the standard layout).
- `docs/openspec/project.md`: conventions. `docs/openspec/specs/<capability>/spec.md`: current behaviour (media, datasource, reminders, identity, settings, offline-sync, platform).
- `docs/openspec/changes/<id>/`: `proposal.md`, `design.md`, `tasks.md`, `specs/<capability>/spec.md` (ADDED/MODIFIED/REMOVED deltas). Phases 2 (settings and data sources), 3 (media: `media-core`, `media-search`), 4 (`reminders`) and 5 (PWA and desktop: `pwa-install`) are archived in `docs/openspec/changes/archive/` and folded into `docs/openspec/specs`. Pending: `ops-helm-chart` (Ops / CI, phase 6: implemented, archived after the owner's VPS rehearsal), `offline-sync` (Offline sync, phase 10, after the first deploy), `push-notifications` (placeholder holding the push preference, subscriptions and the Settings switch) belongs to Push (phase 9). The tree holds Phases 0-5 (owner decision 2026-11-18); later phases live in history and the shelf refs (`refs/shelf/full` is the reuse source for sync/push). No mock user or dev login, ever.
- Flow: proposal -> spec delta (+ OpenAPI change) -> tasks -> implementation -> review. Every behavioural change starts as a proposal. After merge, fold the delta into `docs/openspec/specs` and move the change to `docs/openspec/changes/archive/`.
- Specs captured from iOS have an "Open questions" section; resolve it (record the decision in the spec) before implementing that capability. Reminders rules (`docs/openspec/specs/reminders/spec.md`) are mandatory reading before touching reminders, scheduler or push.

## Agents (`.claude/agents`)
- `architect`: designs, OpenSpec artifacts, OpenAPI, sync; writes no production code.
- `backend-dev`: implements a backend task (Spring, JPA, Flyway, scheduler, Testcontainers).
- `frontend-dev`: implements a frontend task (React, Dexie, outbox, service worker).
- `ui-designer` / `ux-reviewer`: visual design and usability review (iOS-like PWA: safe areas, tab bar, sheets, 44pt targets).
- `code-reviewer`: read-only review of a diff against its OpenSpec change.
One task from `tasks.md` per implementer run; tasks are sized for that.

## Conventions
- Per-user isolation: every user-owned table has `user_id`; every query is scoped; cross-user access returns 404; each module has an isolation test.
- Modulith: modules interact only via published APIs/events, never another module's repositories/entities. Module layout: feature sub-packages plus a `common` sub-package (`media.book`, `media.movie`, `media.common`; `reminders.subscription`, `reminders.license`, `reminders.common`); never public classes in the module root (it holds only `package-info`/the published API); exceptions shared across modules live in `common`.
- Delete asks for confirmation in a dialog and waits for the server (no Undo before the offline sync phase 10). An unrecognized `sourceUrl` is 400 `validation` on `sourceUrl` (no `unsupported_source`).
- Dates: reminder expiry is `DATE` (`YYYY-MM-DD`), instants are UTC `timestamptz`; the user's IANA timezone is stored server-side and used by the scheduler (09:00 local) and, in the client, for "today" and urgency.
- Writes are idempotent (client UUID ids, `mutationId`); never log secrets or license keys.
- Flyway: V001 is edited in place until the first deploy (no V002 before then, includes the Spring Session tables); migrations are append-only from the first deploy on. Tests use real Postgres (Testcontainers), not mocks.
- Data sources: module `datasource` (defaults and keys under `/data-sources`; `/search/...` (search and details, Phase 3) is in the contract, one stored default row per user and type in `user_default_sources`, created with the user via `UserCreatedEvent`; saved keys in `user_source_keys`; no key status); problems about a source use source-agnostic codes (`source_key_*`) and name the source in `Problem.source`. URL parsing and the `HttpUrl` constraint (put on contract fields with `x-field-extra-annotation`) live in `common.validators`. The draft source: the shared rules are `datasource.internal.AbstractDraftResolver` (link and text rules as static methods, plus identify/resolve), the typed beans next to their sources (`internal.book.BookDraftResolver`, `internal.movie.MovieDraftResolver`): plain `MediaResolver` beans qualified `Qualifier(MediaResolver.DRAFT)` (the provider catalogs are `Primary`; `media` injects drafts with the qualifier), a draft ref's `externalId` is its normalized text, and drafts are never in `SourceDirectory`, `/data-sources`, user rows or settings.
- Filters/sort per list are device-local UI state, not synced.
- i18n en/ru/uk. The user's locale is fixed at sign-up (browser Accept-Language on the OAuth callback, `en` if unknown; stored in `user_settings.locale`, never null, changeable in Settings); before sign-in the device locale applies. no emoji in docs/commits unless the product UI needs them.
- `docs/REVIEW_LESSONS.md`: the owner's review remarks as rules; read before writing code, every remark becomes a rule there or an ArchUnit rule in `backend/src/test/.../ArchitectureTests.java`. Rules that need an exception are discussed, not worked around (the frozen baselines in `archunit_store` only shrink).
- `docs/ROADMAP.md` is maintained by the architect; decisions in it are not re-litigated without reason (say so explicitly with reasons).
