# RWX project context

Offline-first PWA (React) + Java 25 / Spring Boot 4 modular monolith. Rewrite of the iOS app "I Wanna RWX", which is a **behavioural reference only** (no data import). Decisions live in `docs/ROADMAP.md`; do not duplicate them here.

## Stack
Java 25, Spring Boot 4.2 (Modulith 2.2), Gradle (Kotlin DSL), Spring Modulith, PostgreSQL + JPA + Flyway, OpenAPI-first (`openapi.yaml` generates server interfaces and the TS client), React + TS + Vite + Tailwind + TanStack Query (Workbox arrives in the PWA phase 5, Dexie in the offline sync phase 11). Local runs on the portal's k3d plus `bootRun` (no Docker Compose), one Helm chart on `portal-lib` installed with `helm upgrade --install` on the portal's k3s (contract in `docs/infra-contract.md`), shared shell package `@davydov-vyacheslav/widgets`.

## Conventions for specs
- `docs/openspec/specs/<capability>/spec.md` = current behaviour (source of truth once a change is archived).
- `docs/openspec/changes/<id>/` = proposal.md, design.md (optional), tasks.md, specs/<capability>/spec.md with `## ADDED|MODIFIED|REMOVED Requirements` deltas.
- Requirements use SHALL; each has at least one `#### Scenario:` with WHEN/THEN.
- Specs captured from iOS carry a `## Open questions` section: places where iOS behaviour is ambiguous or looks like a bug. They MUST be resolved (decision recorded in the spec) before the capability is implemented.
- Dates in reminders are calendar dates (`LocalDate`), instants are UTC; the user's IANA timezone is stored server-side.
- All user data is scoped by `user_id` on every query.
- Published module events are named with an `Event` suffix (`UserCreatedEvent`).

## Schema
`V001__initial_schema.sql` is edited in place until the first deploy (no `V002` before then; it includes the Spring Session JDBC tables). From the first deploy on, Flyway migrations are append-only.

## Capabilities (current iOS behaviour, adapted)
media, datasource (formerly `search`), reminders, identity, settings, offline-sync, platform, app-shell (target behaviour of the PWA; iOS is a reference only)

## Pending changes
Phases 2, 3, 4 and 5 are done and archived in `changes/archive/`: `settings-module`, `settings-screen`, `datasource-defaults`, `datasource-simplification`, `datasource` (Phase 2), `media-core`, `media-search` (Phase 3, 2026-11-19), `reminders` (Phase 4, 2026-11-20), `pwa-install` (Phase 5, 2026-11-21); `project-skeleton` and `identity-github-oauth` too. Pending: `security-hardening` (2026-12-04, backend hardening taken from Pin-map: full CSP and Referrer-Policy, request body limit, per-user limits, create race under the user lock; implemented in the tree, to be archived after the owner checks the SPA, the service worker covers and the app switcher in a browser), `ops-helm-chart` (Ops / CI, roadmap phase 6, implemented 2026-11-21, to be archived as partly superseded after the owner's k3d rehearsal; O15 blocked), `portal-integration` (Portal integration, roadmap phase 7, implemented in the tree 2026-12-03 and folded into `specs/{identity,platform,settings,app-shell}`; not archived until the owner's k3d rehearsal E1 and the reviews B4, F4, R5), `offline-sync` (Offline sync, roadmap phase 11, after the first deploy) and `push-notifications` (Push, phase 10). There is no mock user or dev login anywhere; tests authenticate through a test-only helper. Schema (`V001`) and `api/openapi.yaml` are the source of truth; change docs must be aligned to them (see `docs/TODO.md`).
