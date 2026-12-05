# App and platform contract

What the RWX application (this repo, chart `deploy/chart`) needs from the platform it runs on, and what it offers to it. The platform is the owner's portal (`/Users/davs/dev/temp/proj-javanix-portal`, `infrastructure/`): k3s on one OVH VPS, Sealed Secrets (no Argo CD since 2026-12-02), one CloudNativePG cluster, the OIDC identity provider (IdP) and the `portal-lib` chart. RWX is a consumer: it runs only on the portal, locally in the portal's k3d and in production alike. Design and decisions: `docs/openspec/changes/portal-integration/` (design sections 2 and 6).

Status: version 2, written 2026-12-02 for the change `portal-integration`. It replaces version 1 (embedded or external PostgreSQL chosen by `postgresql.mode`, `pg_dump` CronJob to S3, GitHub OAuth keys, ServiceMonitor and dashboard; change `ops-helm-chart`), which is breaking. Marked "open" below are items on the portal side that do not exist yet (portal prerequisites A2 to A5 of the change); the contract states what RWX needs, not that the portal already provides it. Values named here are chart value keys (`deploy/chart/values.yaml`). A breaking edit bumps the version and is announced in the change that makes it.

## 1. Who owns what

| Concern | RWX (this repo) | Portal |
|---|---|---|
| Namespace `rwx` | uses it, never creates it | creates it with the label `portal.dev/db-access=true` (with the namespace; the local `up.sh` creates it today) |
| Deploy | chart, image and CI that publish them | installs the chart with `helm upgrade --install`, version pinned (owner by hand, CI or ansible later; the portal runs no Argo CD since 2026-12-02) |
| Database, role, backups, restore | consumes one database | the CNPG cluster `postgres` in namespace `persistence` (section 2) |
| Identity | OIDC client, no passwords, no other login | the IdP and the client registration `rwx` (section 3) |
| Secrets | references Secrets by name, never holds values | creates them (Sealed Secrets in production, `up.sh` locally) |
| Ingress controller, class, TLS | an `Ingress` from values | the controller, DNS, cert-manager and the `ClusterIssuer` (open: not written yet) |
| Metrics, logs, traces | emits them (section 6), management port 8081 | no collecting stack yet (portal `TODO.md`, Observability) |
| App switcher list | reads `apps.json` (section 4) | hosts `apps.json` |
| Image and chart | published to GHCR by CI, one version number | pulls them (both packages public) |

Cluster specifics (ingress class, ClusterIssuer, namespace labels) are chart values, never templates.

## 2. Database

The database is the portal's CNPG cluster: one database and one login role per app, not schemas. For RWX both are named `rwx`, created by the entry `{name: rwx, passwordSecret: pg-rwx}` in the `databases` list of the portal's `postgres` chart. The role owns its database. Host `postgres-rw.persistence.svc.cluster.local`, port 5432, database `rwx`; these are chart values (`database.host`, `database.port`, `database.name`), not secret.

Schema: `public` of database `rwx`. The app property `rwx.db.schema` is not set by any deployment (its default is `public`); it exists as a supported setting and is proved on Testcontainers by `SchemaIsolationTests`. Flyway's history table, the V001 tables and the Spring Session tables all live there.

| Object | Where | Keys | Used for |
|---|---|---|---|
| Secret `pg-rwx` | namespace `persistence`, type `kubernetes.io/basic-auth` | `username`, `password` | consumed by the portal's `postgres` chart to create the role; never mounted by RWX |
| Secret `rwx-db` | namespace `rwx` (value `database.existingSecret`) | `username`, `password` | mounted into the pod as files `spring.datasource.username` and `spring.datasource.password` (section 3.3) |

Locally `up.sh` creates both (`ensure_db_secret rwx pg-rwx rwx rwx-db`); in production both are Sealed Secrets (open: A5).

Access: the portal's NetworkPolicy lets only the CNPG cluster's pods, the operator namespace and namespaces labelled `portal.dev/db-access=true` reach 5432. Without the label on `rwx` the pod cannot connect.

Connection rules:
- No pooler. Hikari pool size is a value (`database.poolSize`, default 5); `minimum-idle` is 1, so an idle app holds one connection. The JDBC URL is rendered from host, port and name; there is no credential and no `currentSchema` in it.
- Flyway runs at startup with the same role. V001 is edited in place until the first deploy, so a database from before that may be dropped and recreated (`DROP DATABASE rwx` and `CREATE DATABASE rwx OWNER rwx` as `postgres`, the role and its Secrets survive); from the first deploy on migrations are append-only.
- PostgreSQL is 17 in the portal (`ghcr.io/cloudnative-pg/postgresql:17`); V001 needs no extension. Tests keep Testcontainers with real Postgres and never use this cluster.

Backups and restore are the portal's. Today the portal's `postgres` chart configures no backup (portal `TODO.md`, alert item: CNPG backup age; `authServer/TODO.md` PostgreSQL item). RWX has no backup job and no bucket. Until the portal has verified backups, the only copy of the data is the volume of the node. Stated limits: single node, no HA, downtime on reboot accepted, and an RPO and recovery method that are the portal's to define (no number is promised by RWX; the 24 h RPO of version 1 belonged to the deleted `pg_dump` CronJob). Runbook: `docs/runbooks/db-restore.md`.

## 3. Identity and secrets

### 3.1 IdP client contract (portal prerequisites A2 and A3)

RWX is a confidential OIDC client of the IdP (Spring Authorization Server, GitHub as its only upstream): authorization code flow with PKCE, scopes `openid profile`, no refresh token, no `email`. Registration, one per environment, client id `rwx` (the registration key is never renamed):

| Setting | Value |
|---|---|
| client authentication | `client_secret_basic` |
| grant types | `authorization_code` only |
| redirect URIs | `https://<rwx-host>/api/v1/auth/oidc/callback`; locally also `http://localhost:8080/api/v1/auth/oidc/callback` (bootRun on the host) and `http://rwx.localhost:9000/api/v1/auth/oidc/callback` (RWX inside k3d) |
| post-logout redirect URI | `https://<rwx-host>/` (locally the matching host URLs) |
| proof key | required (PKCE) |
| consent | not required |
| client secret | stored `{bcrypt}` in the IdP's client Secret (production, sealed); RWX holds the plain value in `rwx-oidc` |

URLs the app is given (chart values, rendered into the ConfigMap as `portal.auth.idp.*`, the keys of the shared library `javanix-common-identity`; all required at startup except the last):

| Value | Property | Meaning |
|---|---|---|
| `auth.idp.issuer` | `portal.auth.idp.issuer` | the public issuer, equal to the ID token `iss`; the browser is sent to `<issuer>/oauth2/authorize`, and `<issuer>/connect/logout` is the end-session endpoint |
| `auth.idp.internalUrl` | `portal.auth.idp.internal-url` | optional; base for the server-side calls (`/oauth2/token`, `/oauth2/jwks`) when the issuer is not reachable from the pod; empty means the issuer |
| `auth.idp.clientId` | `portal.auth.idp.client-id` | `rwx` |

There is no OIDC discovery: the app starts while the IdP is down, and an IdP outage blocks sign-in only (an RWX session lasts 30 days). The endpoint paths are the Spring Authorization Server defaults, which the IdP must not override.

Claims RWX reads from the ID token (userinfo is not needed):

| Claim | Required | Use |
|---|---|---|
| `sub` | yes | the only identity key (`credentials.external_id`, credential type `oidc`) |
| `preferred_username` | yes | login, display fallback; a token without it fails the sign-in |
| `name` | no | display name |
| `picture` | no | avatar URL (the CSP `img-src` allows the avatar host) |

Logout is RP-initiated: `POST /api/v1/auth/logout` ends the RWX session and returns the end-session URL with `id_token_hint` and the post-logout redirect. The IdP must end its own browser session there and tolerate an `id_token_hint` whose authorization row it already deleted (it deletes them after about a day), otherwise a user with a day-old RWX session meets an IdP error page. This is IdP prerequisite A2 and is required before the first deploy.

### 3.2 Secrets

| Secret (namespace `rwx`) | Keys | Chart value | Mounted as file |
|---|---|---|---|
| `rwx-db` | `username`, `password` | `database.existingSecret` | `spring.datasource.username`, `spring.datasource.password` |
| `rwx-oidc` | `client-secret` | `auth.idp.existingSecret` | `portal.auth.idp.client-secret` |

Reserved for later phases, same mechanism (a projected file named after the Spring property, no env var): the AES-GCM key set for license keys (Security phase 9, `rwx.crypto...`) and the Web Push VAPID pair (Push phase 10). The names are fixed by those changes.

### 3.3 Rules

- Secrets are mounted as files (`/secrets`, mode 0440, imported with `spring.config.import=configtree:/secrets/`), never env vars, never in values files or the ConfigMap. The chart renders no Secret; the CI values contain no credential.
- Non-secret settings are values rendered into the ConfigMap (`application.yaml`, loaded through `SPRING_CONFIG_ADDITIONAL_LOCATION=file:/config/`): `datasourceContact` (`rwx.datasource.contact`, required, the app fails at startup without it), `portal.appsUrl`, `database.*`, `auth.idp.*`, `ingress.host`.
- Production secrets are Sealed Secrets in the portal repo (encrypted with the controller's key, safe in git); locally `up.sh` generates them. Nobody pastes a secret into a runbook, a shell history line, a log or a ConfigMap.

## 4. `apps.json`

The switcher in the shell (wide screens only) reads a static public JSON file, `{"version": 1, "apps": [...]}`, schema in the widgets package (`ui-widgets/docs/apps-json.md`). The portal hosts it; RWX only reads it.

| Need | Detail |
|---|---|
| URL | public, given at deploy time as `portal.appsUrl` (served to the SPA by `GET /api/v1/portal`, which is still an open question of the change); empty means no switcher |
| fetch | `GET`, `Accept: application/json`, no cookies, so no authentication |
| CORS | `Access-Control-Allow-Origin: *` when its origin differs from RWX |
| entries | `rwx` and `skills`, each with `id`, `name`, `url`; `icon` optional, a square `https` image, on the same public origin as `apps.json` (the CSP `img-src` gains that origin only when `appsUrl` is set) |
| cache | the service worker does not cache it; the widgets keep their own last-good copy in `localStorage` |

Open (A2): the origin that hosts `apps.json` and the icons does not exist yet.

## 5. Ingress, TLS, forwarded headers

Values (the chart renders them through `portal-lib`'s ingress):

| Value | Meaning |
|---|---|
| `ingress.enabled` | default true |
| `ingress.className` | `ingressClassName`; empty means the cluster default class |
| `ingress.host` | the public host, required |
| `ingress.annotations` | free-form, controller specifics (the chart ships none) |
| `ingress.tls.enabled`, `ingress.tls.secretName` | adds the `tls` block (default secret `rwx-tls`) |
| `ingress.tls.clusterIssuer` | name of a `ClusterIssuer`; adds `cert-manager.io/cluster-issuer` |

What the app needs from the ingress: HTTPS termination with `X-Forwarded-Proto` and `X-Forwarded-Host` (`server.forward-headers-strategy=framework` is set; the OIDC `redirect_uri`, the post-logout URI and the `Secure` session cookie derive from them); no path rewriting; request bodies up to 1 MB; it must not override `Cache-Control` (the service worker and manifest rely on `no-cache`). Only port 8080 is behind the Ingress.

The HTTP to HTTPS redirect is not the chart's: it is the platform's, and it is required, because a plain-HTTP request carrying `X-Forwarded-Proto: http` builds an `http` `redirect_uri` that the IdP rejects (open: portal item). The app trusts forwarded headers from anything that can reach 8080, so only the ingress controller may (NetworkPolicy, section 7).

## 6. Pod, ports, probes and observability

One pod, replicas 1 (`values.schema.json` rejects more until the data-source rate limiter DS-B16 and the Phase 10 scheduler lock exist). Image runs as uid 10001 with a read-only root filesystem, no capabilities, `RuntimeDefault` seccomp, no service account token (all from `portal-lib`). Resources are values (requests 320Mi and 250m CPU, limit 448Mi memory, measured in `docs/footprint.md`); the JVM flags live in the image (heap capped at 128m, serial collector, Spring AOT), `javaOpts` is empty and, when set, replaces them all.

Management port (since `portal-lib` 0.2.0, 2026-12-02): the chart sets `MANAGEMENT_SERVER_PORT=8081` (from the `extraPorts` entry named `management`, `internal: true`: a container port, no Service port) and the whole actuator moves there, open on that port and never behind the Ingress.

| Aspect | Contract |
|---|---|
| management port | 8081, container-only |
| probes | startup and readiness `/actuator/health/readiness`, liveness `/actuator/health/liveness`, all on `management` |
| public exposure | `/actuator/*` is 404 on the public port 8080 |
| metrics | `/actuator/prometheus` on 8081; reachable by a scraper only from a namespace set in `networkPolicy.monitoringNamespaceLabels` (empty today: nobody) and, for a scrape, a Service port or pod-level discovery on the portal side |
| update strategy | `Recreate` (`strategy.type`) |

What the app emits regardless of the port:

| Signal | Contract |
|---|---|
| Metrics | Prometheus text at `/actuator/prometheus`: JVM, process, HTTP server, Hikari; every series tagged `application=rwx` and `version=<app version>`; no histogram buckets, no business metrics |
| Logs | one JSON object per line on stdout, Elastic Common Schema (`logging.structured.format.console=ecs`); no secrets, license keys, provider keys, tokens or user query text above DEBUG |
| Traces | not implemented (deferred, owner decision); no OTLP endpoint in the chart |
| Build info | `/actuator/info` carries `build.version`, `build.time`, the commit; the UI shows the version at the bottom of Settings |

No ServiceMonitor or dashboard exists in this chart: the portal has no monitoring stack yet (portal `TODO.md`, Observability; the stack is VictoriaMetrics plus Alloy, decision in the portal's `docs/runbooks/observability-stack.md`). Until it exists `kubectl logs`, `kubectl top` and the probes are the observability (`docs/runbooks/observability.md`).

## 7. Labels, selectors, network

- Objects carry the `portal-lib` labels: `app.kubernetes.io/name` (the chart name `rwx`), `app.kubernetes.io/instance` (the release, `rwx`), `app.kubernetes.io/version`, `app.kubernetes.io/managed-by`. Every object is named after the release. The Service port is `service.port` of `portal-lib` (80), the container port 8080.
- One NetworkPolicy, app only (`networkPolicy.enabled`, default true): ingress on 8080 from the namespace selected by `networkPolicy.ingressControllerNamespaceLabels` (default `kubernetes.io/metadata.name: kube-system`, where k3s keeps Traefik). Egress is open: the app calls the IdP, Postgres, Open Library and TMDb. Kubelet probes are not filtered. Postgres rules belong to the portal's `postgres` chart. The portal has no default-deny policy yet (recommended there).
- Namespace `rwx` needs the label `portal.dev/db-access=true` (section 2).

## 8. Image and chart

`ghcr.io/davydov-vyacheslav/rwx` (`image.repository`), one image with the frontend inside, linux/amd64 only. Tags: `X.Y.Z` and `X.Y` on a release tag `vX.Y.Z`, `edge` and `sha-<7>` on a push to `main`, no `latest`. The chart is published as an OCI chart to GHCR with `--version X.Y.Z --app-version X.Y.Z`, so one number pins chart and image (the image tag defaults to `Chart.appVersion`); the portal's production bump is that one number (a manual edit in the portal repo first; CI-driven bump is an open owner question). Both packages must be public: a package GitHub creates on first push is private, and an `ImagePullBackOff` is the symptom. The chart depends on `portal-lib` 0.2.1, published by the portal as the public chart `oci://ghcr.io/davydov-vyacheslav/charts/portal-lib`; `helm dependency build` pulls it and `Chart.lock` pins the digest.

## 9. Constraints the platform must respect

- Replicas 1 until DS-B16 and the Phase 10 scheduler lock exist.
- Migrations are append-only from the first real deploy; before it V001 is edited in place and a development database may be wiped, a production one never.
- A PostgreSQL major upgrade is the portal's operation on its cluster (a dump and restore or the operator's own path); RWX is told in advance and re-checks readiness afterwards.
- The IdP is a dependency of sign-in only. Its signing key and issuer must be stable (open: A2); a lost key does not end RWX sessions.
- Single node, no HA, downtime on a node reboot or k3s upgrade accepted.

## 10. Relation to the portal

This repo is a consumer. The portal repo owns the Application, the sealed Secrets, `envs/<env>` values, the database entry, the IdP client registration, DNS, certificates and the node. RWX owns the app, the chart, the image and its CI, the runbooks for deploying and checking RWX, and this contract. A change to a section here is a change to the matching file in the portal repo and is announced in the OpenSpec change that makes it.
