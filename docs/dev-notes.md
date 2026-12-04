# Dev notes

Local setup and manual smoke checks that automated tests cannot do.

## Access to the widgets package

The frontend depends on `@davydov-vyacheslav/widgets`, published to GitHub Packages (`npm.pkg.github.com`), which asks for a token even for a public package. `npm ci` and `docker build` need one in `NODE_AUTH_TOKEN` (`frontend/.npmrc` reads it).

1. Create a classic personal access token with the single scope `read:packages` (GitHub, Settings, Developer settings).
2. Keep it out of plain text files. On macOS put it in the Keychain once and read it when the shell starts:
   - store: `security add-generic-password -a "$USER" -s npm-github-read -w` (it prompts for the token);
   - `~/.zshrc`: `export NODE_AUTH_TOKEN=$(security find-generic-password -a "$USER" -s npm-github-read -w 2>/dev/null)`.
3. Check: `cd frontend && npm view @davydov-vyacheslav/widgets version`.
4. Docker build: `docker build -f deploy/Dockerfile --secret id=npm_token,env=NODE_AUTH_TOKEN .` (the token is a BuildKit secret and reaches no layer).
5. CI: the package must grant this repository access (the package's settings, Manage Actions access, role Read); then `secrets.GITHUB_TOKEN` is enough and no secret is stored in the repository.

## Setup

One path: the portal's local cluster (k3d) provides the IdP and the Postgres; the app runs on the host with `bootRun`. There is no compose stack and no database of its own. Prerequisites: Docker, k3d, kubectl, helm, a JDK and Node.

Dependency: this path needs the portal-side local entries (portal tasks A3 local: client `rwx`; A6: database `rwx`, role secret `pg-rwx`, namespace `rwx` labelled `portal.dev/db-access=true`). Until they exist the steps below do not work end to end; see "Stopgap until A6".

1. In the portal repo (`proj-javanix-portal`): `infrastructure/local/up.sh`. It needs a GitHub OAuth App owned by the IdP in the git-ignored `infrastructure/local/.env` (the portal's README has the steps). It is idempotent; re-run it to pick up new entries. The IdP is then on `http://localhost:9000`.
2. In this repo: `cp deploy/local/.env.example deploy/local/.env` (git-ignored). Set `PORTAL_AUTH_IDP_CLIENT_SECRET` (the keys are those of the shared library `javanix-common-identity`: `PORTAL_AUTH_IDP_ISSUER`, `PORTAL_AUTH_IDP_CLIENT_ID`, `PORTAL_AUTH_IDP_CLIENT_SECRET`; an older copy of the file with `RWX_AUTH_IDP_*` must be renamed) (the plain secret of client `rwx`, from the portal's local setup) and `RWX_DATASOURCE_CONTACT` (an email or URL for the Open Library User-Agent; the app fails at startup without it). The client has two redirect URIs; this path uses `http://localhost:8080/api/v1/auth/oidc/callback`.
3. Terminal 1: `infrastructure/local/db-forward.sh rwx` (portal repo). It forwards `svc/postgres-rw` of namespace `persistence` to `127.0.0.1:5432` (reconnects when the pod restarts) and prints `export SPRING_DATASOURCE_URL/USERNAME/PASSWORD=...` read from the Secret `pg-rwx`. Leave it running. It uses the current kubectl context: make sure it is the k3d one.
4. Terminal 2, from the repo root: `set -a; . deploy/local/.env; set +a`, then paste the three exports from terminal 1, then `cd backend && SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun`. For the built frontend (PWA checks) run `cd frontend && npm ci && npm run build` and add `-PfrontendDist=../frontend/dist` to the `bootRun` command (the Gradle property `frontendDist` copies it into the static resources).
5. Open `http://localhost:8080` and sign in through the IdP. The OIDC callback lands on the backend origin, so `npm run dev` (5173) cannot be used for login.

Tests do not use any of this: they run on Testcontainers (a real Postgres started from Docker) and need only Docker, never the k3d database.

### Reset the database

V001 is edited in place until the first deploy. After such an edit the local DB must be recreated, or Flyway rejects the checksum. Stop the app, then:

```
kubectl -n persistence exec postgres-1 -- psql -U postgres -c 'DROP DATABASE rwx WITH (FORCE)'
kubectl -n persistence exec postgres-1 -- psql -U postgres -c 'CREATE DATABASE rwx OWNER rwx'
```

The role and the Secret `pg-rwx` survive. Start the app again; Flyway applies V001. Expect `DROP DATABASE` and `CREATE DATABASE` as output. Note that the next sign-in creates a new user (the dev dataset below must be applied again).

### Stopgap until A6

Not the supported path. With the portal cluster up but no `rwx` database yet, create the role and database by hand, and the Secret that `db-forward.sh` reads (choose a throwaway password; it stays in the cluster):

```
kubectl -n persistence exec postgres-1 -- psql -U postgres -c "CREATE ROLE rwx LOGIN PASSWORD '<throwaway>'"
kubectl -n persistence exec postgres-1 -- psql -U postgres -c 'CREATE DATABASE rwx OWNER rwx'
kubectl -n persistence create secret generic pg-rwx --from-literal=username=rwx --from-literal=password='<throwaway>'
```

### Full chart in k3d (optional)

To try what the chart deploys, install `deploy/chart` into the k3d cluster with `helm upgrade --install` (the same command production uses, see `docs/runbooks/deploy.md`): host `rwx.localhost`, image pushed to `localhost:5001`, database host `postgres-rw.persistence.svc.cluster.local`, the IdP public issuer `http://localhost:9000` with `internal-url` set to the in-cluster IdP service, redirect URI `http://rwx.localhost:9000/api/v1/auth/oidc/callback`. The Secrets `rwx-db` (created by `up.sh` with A6) and `rwx-oidc` must exist in namespace `rwx`. Verified 2026-12-02 with `deploy/local/values-local.yaml`: `docker build -f deploy/Dockerfile -t localhost:5001/rwx:dev . && docker push localhost:5001/rwx:dev`, then `helm upgrade --install rwx deploy/chart -n rwx -f deploy/local/values-local.yaml --wait`; the browser opens `http://rwx.localhost:9000`. The pod comes up Ready, the sign-in redirect points at the IdP with the right `redirect_uri`, and with the portal's monitoring stack installed its metrics reach VictoriaMetrics. The full browser sign-in through the IdP was not exercised.

## Dev preview sources

With the `dev` profile only (set by `SPRING_PROFILES_ACTIVE=dev` in Setup), `datasource/internal/DevPreviewSources.java` adds made-up sources (books: Hardcover, Library of Congress, Google Books; movies: OMDb, Trakt, Kinopoisk) to Settings > Sources so the section can be tried with several rows. Their default and key state lives in memory per user and resets on restart; any non-blank key is accepted, nothing is stored or sent. The bean does not exist in any other profile.

## Dev dataset

After signing in once, fill the account with varied books, movies, subscriptions and licenses (all urgency states, lifetime, long and Cyrillic titles, drafts and source items):

With `db-forward.sh` running and the `SPRING_DATASOURCE_*` exports set:

`PGPASSWORD="$SPRING_DATASOURCE_PASSWORD" psql -h localhost -U "$SPRING_DATASOURCE_USERNAME" rwx -v ON_ERROR_STOP=1 -f deploy/local/dev-seed.sql`

It targets the newest user who signed in (an `oidc` credential) (`-v user_id=<uuid>` for another), is safe to re-run (it replaces its own fixed-id rows and refreshes the reminder dates relative to today) and leaves your other rows alone. Books and movies from Open Library and TMDb are real works (ids, links, covers, posters); the rest are drafts. A credential-less self-test user (`11111111-1111-1111-1111-111111111111`, seeded the same way) lives in the local DB for data checks; nobody can sign in as it. Plain SQL on purpose: there is no dev login or seeding code in the app.

## Smoke checks

- `GET /actuator/health` returns 200 `{"status":"UP"}`; `/` shows the login page when signed out.
- Sign in through the IdP (GitHub behind it): you land on the app with your IdP name, avatar and Sign out. A reload stays signed in (`SESSION` cookie HttpOnly, SameSite=Lax; readable `XSRF-TOKEN`). Logout returns to the login page. Signing in again gives the same account (`select count(*) from users` stays 1).
- Login failure is covered by the OIDC login tests (B1); the log line is `Login failed: <class> (error code <code>)`.

DB access: `kubectl -n persistence exec postgres-1 -- psql -U postgres -d rwx -c "<sql>"`.

**Two sessions**: sign in in a private window too, log out there; the normal window must stay signed in (`select count(*) from spring_session` shows a row per live session).

**Export**: copy `SESSION` from devtools, then `curl -s -H "Cookie: SESSION=<value>" http://localhost:8080/api/v1/me/export | jq .` shows only `exportedAt`, your `user`, `settings` and `dataSources` (the chosen defaults, never a key), no session ids or tokens. `/api/v1/me` shows id, display name and avatar only.

**Account deletion** (destructive: removes the user and all its sessions): copy `SESSION` and `XSRF-TOKEN`, then `curl -i -X DELETE -H "Cookie: SESSION=<s>; XSRF-TOKEN=<x>" -H "X-XSRF-TOKEN: <x>" http://localhost:8080/api/v1/me` returns 204; every window then shows the login page and `users` is empty. Without the `X-XSRF-TOKEN` header it returns 403 and deletes nothing.

## Visual review of the Settings screen (Phase 2)

1. Set up as in "Setup" (`deploy/local/.env` needs `RWX_DATASOURCE_CONTACT`; the app fails at startup without it).
2. Start `db-forward.sh` and `bootRun`, open `http://localhost:8080`, sign in through the IdP.
3. Walk through: Account (avatar or initials, Sign out), Sources (Open Library: no key; TMDb: key save/replace/remove, wrong key shows the per-source error), Language (en/ru/uk applied at once), Timezone (device zone offer, Keep UTC), Account data (export download, delete confirmation).
4. Check light and dark (system setting), a narrow window (about 375 px) and a long ru/uk label. The default-source radio is hidden while a type has one source; to see it, temporarily register a second source.
5. `npm run dev` (5173) serves only the signed-out login page: the OIDC callback lands on :8080.

## PWA: trying it locally (desktop Chrome or Edge)

The service worker is off in `npm run dev`; it exists only in a production build, so use `bootRun` with a built frontend (the Spring jar serves it) at `http://localhost:8080` (`localhost` counts as a secure context).

1. Rebuild the frontend, start `bootRun` (see Setup), open `http://localhost:8080`, sign in through the IdP (the sign-in page is the shell as a decoration: dimmed sidebar, large icon, one line, the sign-in button).
2. DevTools > Application: Manifest (name RWX, three icons, no warnings), Service Workers (`sw.js` activated), Cache Storage (precache plus `covers-v1` once covers have loaded).
3. Install: the install icon in the address bar, or Settings > App > "Install app" (the row exists only while the browser offers the install and the app is not installed; it disappears once installed). The installed window must open standalone.
4. Offline: DevTools > Network > Offline, reload. The shell opens and shows "Can't reach the server"; images seen before still show, new ones show the book or movie placeholder. Navigation to `/api/...`, `/actuator/...` and `/oauth2/...` is never answered by the worker.
5. Update: change anything in the frontend, rebuild it and restart `bootRun`, resume or reload the open tab: the toast "A new version is available" appears (the check runs on focus and when the network returns, at most every 30 minutes; DevTools > Service Workers "Update" forces it); Reload applies it. "Update on reload" and "Clear site data" in DevTools reset the state.
6. Regenerate the icons (ImageMagick 7): `frontend/scripts/make-icons.sh "<path to AppIcon 1.png>"` (the artwork is in the iOS project, `Assets.xcassets/AppIcon.appiconset`); it writes the five PNGs in `frontend/public` and checks their corners.

## After the first deploy: iPhone checks

Owner checks on a real iPhone once there is an HTTPS deployment (details and reasoning: `docs/openspec/changes/archive/pwa-install/design.md` section 10; the leftovers are tracked in `docs/TODO.md`).

1. Add to Home Screen from Safari: the icon is the full-bleed artwork, no black corners, label "RWX"; the app launches standalone, no Safari chrome.
2. Sign-in inside the standalone app: the IdP's sign-in (GitHub behind it) opens and returns, and the user is signed in in the PWA; the cross-origin hop is now RWX to the portal IdP to GitHub and back. This is the riskiest check: iOS may hand the cross-origin navigation to an in-app browser whose cookies differ from the app's.
3. The session persists after killing and relaunching the app, and after a day.
4. Dark mode: the dark placeholder and the dark `theme-color`; safe-area gutters (status bar, home indicator); ru and uk.
5. Airplane mode, launch: the shell appears from the precache (no "Safari cannot open the page") and shows "Can't reach the server"; covers seen before still show.
6. Update: deploy a second build, resume the app: the toast appears within one resume (or after the 30-minute throttle), Reload applies it; ignoring it, a cold launch has the new version.
7. Settings in standalone: no App row; in Safari (not installed) the "Add to Home Screen" row opens the three steps, whose menu names must match the real iOS wording in en, ru and uk.
8. Add to Home Screen from Chrome or Edge on iOS (16.4+) works through the same steps.
9. Covers: Open Library and TMDb images load under the CSP (no blocked images in the Web Inspector console) and come from the cache on the second launch.
10. Storage eviction: after a week unused the app still launches.

Also from earlier phases: the media screens (safe area at the tab bar and the sticky search row, the add sheet with the keyboard, swipe-to-delete, nested sheets with VoiceOver), the reminders screens (date wheel, 320 px widths in ru and uk, dark contrast of the selected segment) and the account data export download (it may open a share sheet instead of saving).
