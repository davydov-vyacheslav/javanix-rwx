# RWX frontend

## Run against a backend on :8080

```sh
eval "$(fnm env --shell zsh)"; fnm use 24   # Node 24 (see .node-version)
npm ci
# database and env: see ../docs/dev-notes.md (portal repo infrastructure/local/db-forward.sh rwx)
(cd ../backend && ./gradlew bootRun --args=--spring.profiles.active=dev)
npm run dev                                 # http://localhost:5173, /api and /actuator proxied to :8080
```

`src/api/schema.d.ts` is generated from `../api/openapi.yaml` by `npm run api:gen` (run automatically before dev, build, lint, typecheck, test).
`VITE_APP_VERSION` (build time, from the portal's `scripts/ci/version.sh`, run by CI) is shown as "RWX <version>" in the About group of Settings, next to a link to the source code (`SOURCE_URL` in `features/settings/AboutSection.tsx`); empty or unset shows `dev`.
Checks: `npm run format:check` (Prettier; `npm run format` rewrites), `npm run lint`, `npm run typecheck`, `npm test -- --run`, `npm run build`.
