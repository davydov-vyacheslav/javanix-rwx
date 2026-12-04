# RWX

Offline-first PWA (React) + Spring Boot 4.2 / Java 25 modular monolith. Decisions: [docs/ROADMAP.md](docs/ROADMAP.md).

Prerequisites: JDK 25, Node 24 (`frontend/.node-version`), Docker.

Dev loop: the app runs on the host with `bootRun`; the portal's local cluster (k3d) provides the IdP and Postgres. Setup and smoke checks: [docs/dev-notes.md](docs/dev-notes.md) (`deploy/local/`).
1. Database and env: `infrastructure/local/db-forward.sh rwx` (portal repo) (own terminal), `cp deploy/local/.env.example deploy/local/.env`
2. Backend: `cd backend && ./gradlew bootRun --args=--spring.profiles.active=dev`
3. Frontend (hot reload on :5173, proxies `/api` to :8080): `cd frontend && npm ci && npm run dev`. Sign-in needs the app served on http://localhost:8080 (the OIDC callback lands on the backend origin).

There is no mock or dev login and no compose stack. `RWX_DATASOURCE_CONTACT` (an email or URL for the provider User-Agent) is required at startup.

Checks: `cd backend && ./gradlew test`; `cd frontend && npm run lint && npm run typecheck && npm test -- --run && npm run build`; `npx @redocly/cli@2.78.0 lint api/openapi.yaml --config api/redocly.yaml`.

Layout:
- `api/openapi.yaml` the contract (server interfaces and TS types are generated)
- `backend/` Gradle project, package `com.javanix.rwx`
- `frontend/` Vite + React
- `docs/` ROADMAP.md, `openspec/` (specs, changes), `design/` (design system, prototypes)
- `deploy/` `Dockerfile`, `chart/` (Helm, on `portal-lib`), `ci/` (version, chart checks), `local/` (bootRun env, dev seed, k3d chart values)

## License

GNU Affero General Public License v3.0 or later (AGPL-3.0-or-later), see `LICENSE`.
