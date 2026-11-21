# App and infrastructure contract

What the RWX application (this repo, chart `deploy/helm/rwx`) needs from the platform it runs on, and what it offers to it. It is written so that a future shared-infra project (ingress controller, cert-manager issuers, monitoring stack, a shared Postgres, backup buckets) can be extracted when a second consumer exists, without changing the app: infra provides the things named here, the chart consumes them through values and does nothing cluster-specific. Design and decisions: `docs/openspec/changes/ops-helm-chart/`.

Status: implemented 2026-11-21 (change `ops-helm-chart`, tasks O1-O14; the VPS rehearsal is still open). Names marked (default) are chart value defaults, not hard requirements. Version of this contract: 1; a breaking edit bumps it and is announced in the change that makes it.

## 1. Who owns what

| Concern | App chart (this repo) | Platform / infra (today: the operator by hand on the VPS) |
|---|---|---|
| Namespace | uses the one it is installed into (default `rwx`); never creates it | creates it, applies the namespace labels in section 8 |
| Ingress controller, IngressClass | an `Ingress` with `ingressClassName` from values | installs the controller; names the class |
| TLS | `cert-manager.io/cluster-issuer` annotation and a TLS secret name from values | cert-manager and the `ClusterIssuer` |
| DNS | none | A record to the node |
| Database | embedded mode: StatefulSet in the chart; external mode: consumes a Secret | external mode: Postgres, database, role, schema (section 2) |
| Secrets | references Secrets by name (`existingSecret`); never holds real values in git | creates them (kubectl, later sealed-secrets or SOPS) |
| Backups | embedded mode: the CronJob; external mode: off by default | external mode: backups belong to the shared Postgres owner; bucket and its lifecycle |
| Metrics, logs, traces | emits them (section 6) | Prometheus, Loki, Grafana, OTLP collector; not part of this chart |
| Image | published to GHCR by CI | pulls it (the package must be public) |

The chart works with nothing from infra but a cluster, an ingress controller, cert-manager and a default StorageClass (embedded mode), and every one of them is named in values.

## 2. Database

Two modes, `postgresql.mode: embedded | external`; the application cannot tell them apart, it only reads the Secret below and the schema name.

### 2.1 Secret `<release>-db` (default name; value `db.existingSecret`)

| Key | Required | Content |
|---|---|---|
| `jdbc-url` | yes | `jdbc:postgresql://host:5432/dbname` (no credentials, no `currentSchema`; the schema is separate) |
| `username` | yes | the application role |
| `password` | yes | its password |
| `migration-jdbc-url` | no | direct (non-pooled) URL used by Flyway only; default `jdbc-url` |
| `migration-username` | no | role for Flyway; default `username` |
| `migration-password` | no | its password; default `password` |

Set all three `migration-*` keys or none: the chart wires each to its Flyway env var as an optional key, and a partial set (for example only the URL) is not verified.

The schema name is not secret: value `db.schema` (default `rwx`), exported to the app as `RWX_DB_SCHEMA`. Embedded mode: the chart generates the Secret once (`lookup` plus `helm.sh/resource-policy: keep`) unless `db.existingSecret` is set; production on the VPS sets it. Embedded mode also generates the administrative Secret `<release>-postgresql-admin` (key `password`; the user is always `postgres`, the database `rwx`), once with `lookup`, kept on uninstall, with no `existingSecret` option; only the Postgres image entrypoint uses it (the app and the backup job never do). In embedded mode the init script reads the app role's password only when the data directory is empty, so changing the password in `db.existingSecret` later needs `ALTER ROLE rwx_app PASSWORD ...` in Postgres as well.

Env mapping (Spring relaxed names): `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD`, `RWX_DB_SCHEMA`, `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`.

### 2.2 What external mode must provide (provisioned outside the app)

The application runs as a plain role: not superuser, no `CREATEROLE`/`CREATEDB`, no right to create objects in `public`. It owns one schema and not the database (the database belongs to the administrative role). The app never creates the schema, role or extension; it needs no extension (V001 has no `CREATE EXTENSION`, `gen_random_uuid()` is core since PostgreSQL 13; the target is 18).

```sql
-- as the administrative/provisioning role of the shared server (<admin role>), once per consumer
CREATE ROLE rwx_app LOGIN PASSWORD '<from the Secret>' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE rwx OWNER <admin role>;       -- never rwx_app; or an existing shared database
REVOKE ALL ON DATABASE rwx FROM PUBLIC;
GRANT CONNECT ON DATABASE rwx TO rwx_app;
\c rwx
REVOKE ALL ON SCHEMA public FROM PUBLIC;      -- default on PostgreSQL 15+, stated for older servers; rwx_app gets no CREATE on public
CREATE SCHEMA rwx AUTHORIZATION rwx_app;      -- rwx_app owns only this schema
ALTER ROLE rwx_app IN DATABASE rwx SET search_path = rwx;
```

Why the database is not owned by `rwx_app`: since PostgreSQL 15 the database owner implicitly can create objects in `public` (via `pg_database_owner`), so an app-owned database would not be isolated by privileges.

Migrations and the runtime use the same role by default (it owns the schema). A least-privilege split (an owner role for Flyway via the `migration-*` keys, a DML-only role for runtime with `ALTER DEFAULT PRIVILEGES ... GRANT SELECT, INSERT, UPDATE, DELETE`) is possible and covered by the same keys; it is not the default.

What lives in the schema: all of V001 including `SPRING_SESSION*`, the Flyway history table `flyway_schema_history`, and later the Bucket4j table and any migration. Nothing is created in `public`; an integration test proves it (task O1).

### 2.3 Pooling and connection rules

- No PgBouncer or other pooler by default. Hikari pool size is a value (`db.poolSize`, default 5 for the single-node install).
- Flyway uses its own connection settings (`migration-*`) so a pooler can be put in front of runtime traffic later while migrations stay direct. Flyway takes a session-level advisory lock; behind a transaction-pooling pooler it breaks. Runtime behind transaction pooling additionally needs `prepareThreshold=0` in the JDBC URL (server-side prepared statements break), which the operator sets in `jdbc-url`.
- Connections use `sslmode` from the URL (`jdbc-url` carries it); embedded mode is cluster-internal without TLS and protected by NetworkPolicy and a password.

### 2.4 Backups (embedded mode)

CronJob `<release>-pgdump`: `pg_dump --format=custom --no-owner --no-acl --schema=<db.schema>`, daily (value `backup.schedule`, default `17 3 * * *`, node time), uploaded to S3-compatible storage.

Secret `<release>-backup-s3` (value `backup.existingSecret`):

| Key | Content |
|---|---|
| `access-key-id` | S3 access key |
| `secret-access-key` | S3 secret |

Non-secret values: `backup.s3.endpoint` (OVH: `https://s3.<region>.io.cloud.ovh.net`), `backup.s3.region`, `backup.s3.bucket`, `backup.s3.prefix` (default `rwx/`). Object name `<prefix><yyyy>/<mm>/rwx-<db.schema>-<yyyymmddThhmmssZ>.dump`. The bucket is private. Retention is the bucket's lifecycle rule (default: expire after 30 days); infra owns that rule. The job credential needs put, get and list on the bucket and no delete: a strictly put-only credential cannot run `rclone check`, which verifies the upload. The chart has no prune step; if the storage cannot do lifecycle, prune by hand with the `rclone` command in `docs/runbooks/deploy.md` section 10. Server-side encryption is the bucket's business; dumps hold user data and, until the Security phase, plaintext license keys and TMDb keys, so the bucket must never be public and the credential is scoped to that bucket.

A backup is trusted only after a restore into a clean database has been done and checked (`docs/runbooks/db-restore.md`, exit criterion of the change). External mode: `backup.enabled=false`; whoever runs that Postgres backs up its databases.

## 3. Application secrets

Secret `<release>-app` (value `app.existingSecret`):

| Key | Phase | Env | Content |
|---|---|---|---|
| `github-client-id` | now | `RWX_GITHUB_CLIENT_ID` | GitHub OAuth App id (callback `https://<host>/api/v1/auth/github/callback`) |
| `github-client-secret` | now | `RWX_GITHUB_CLIENT_SECRET` | its secret |
| `crypto-keys` | Security (8) | name fixed by that change | versioned AES-GCM key set for license keys; the key name is reserved here, the format belongs to phase 8 |
| `vapid-public-key`, `vapid-private-key` | Push (9) | fixed by that change | Web Push VAPID pair; reserved here |

Non-secret app settings are values, not Secret keys: `app.datasourceContact` (`RWX_DATASOURCE_CONTACT`, required, the app fails at startup without it), `ingress.host` (public host, used by the Ingress; there is no `app.host`), the locale list is not configurable. The app fails fast on empty GitHub credentials; the chart does not mask that.

Rules: the chart never templates a real secret value from a values file in a non-CI install (CI and kind use `ci/values-kind.yaml` with dummy values and `secrets.create=true`); secrets are never put in `--set` on a shell history, never logged, never in ConfigMaps.

## 4. Ingress and TLS

| Value | Meaning |
|---|---|
| `ingress.enabled` | default true |
| `ingress.className` | `ingressClassName`; empty = cluster default class |
| `ingress.host` | the public host (DNS A record points at the node) |
| `ingress.clusterIssuer` | name of a `ClusterIssuer`; when set the chart adds `cert-manager.io/cluster-issuer` and a `tls` block (secret `<release>-tls`) |
| `ingress.annotations` | free-form, for controller specifics (the chart ships none) |

HTTP to HTTPS redirect: not provided by the chart. Without it, plain HTTP with `X-Forwarded-Proto: http` builds a wrong OAuth `redirect_uri`; the platform should redirect globally (on k3s, a Traefik `HelmChartConfig`; open item, `design.md` section 18).

Convention for the issuer names infra publishes: `letsencrypt-staging` and `letsencrypt-prod` (ACME HTTP-01; a wildcard is not needed).

What the app needs from the ingress: HTTPS termination with `X-Forwarded-Proto` and `X-Forwarded-Host` set (the app runs `server.forward-headers-strategy=framework`; the OAuth redirect and the `Secure` session cookie depend on it); no buffering that breaks nothing in particular, no path rewriting, request bodies up to 1 MB; it must not override `Cache-Control` (the service worker and the manifest rely on `no-cache`). Only the app port (8080) is behind the Ingress; the management port (8081) never is. The app trusts forwarded headers from anything that can reach 8080, so only the ingress controller may reach it (NetworkPolicy, default on, namespace selector in section 8).

## 5. Pod, ports and probes

| Port | Name | Use | Behind Ingress |
|---|---|---|---|
| 8080 | `http` | the app (API, static files, OAuth) | yes |
| 8081 | `management` | `/actuator/health/**`, `/actuator/info`, `/actuator/prometheus`, no authentication | never |

Probes (kubelet, on `management`): startup and liveness `/actuator/health/liveness`, readiness `/actuator/health/readiness`. The image runs as a numeric non-root user (10001), read-only root filesystem with a `/tmp` emptyDir, no capabilities, `seccompProfile: RuntimeDefault`, no service account token. Resources are values: default requests 512Mi memory and 250m CPU, limit 768Mi memory, no CPU limit; the heap is 70% of the container limit (`-XX:MaxRAMPercentage`), overridable through `JAVA_TOOL_OPTIONS` in values (`app.javaOpts`). Replicas: 1; `values.schema.json` rejects more until the multi-replica prerequisites are done (section 9). Update strategy `Recreate` while replicas are 1 (a few seconds of downtime, no two instances against one schema); a node reboot or a k3s upgrade also means downtime, accepted.

## 6. Observability the app emits (the app side of the contract)

| Signal | Contract | Default |
|---|---|---|
| Metrics | Prometheus text at `management:/actuator/prometheus`: JVM, process, Tomcat/HTTP server, Hikari; every series carries the tags `application=rwx` and `version=<app version>` | on |
| Logs | one JSON object per line on stdout in the Elastic Common Schema (`logging.structured.format.console=ecs`), no files; no secrets, no license keys, no provider keys or user query text above DEBUG | JSON in the chart, plain text in `dev` |
| Traces | not implemented in v1 (deferred with the OpenTelemetry starter, owner decision); the chart has no `observability.otlp.endpoint`. The reserved design: OTLP only if `OTEL_EXPORTER_OTLP_ENDPOINT` is non-empty, else no connection is attempted | off |
| Build info | `/actuator/info` (management) carries `build.version`, `build.time` and the commit under `info.build.*` (commit from `-PgitSha`); the UI shows the version as a muted line at the bottom of Settings | on |
| ServiceMonitor | rendered only if `observability.serviceMonitor.enabled`; labels from `observability.serviceMonitor.labels` (the selector the Prometheus of the platform uses, e.g. `release: kube-prometheus-stack`), `interval` 30s, port `management` | off |
| Dashboard | ConfigMap with one Grafana dashboard JSON, only if `observability.dashboard.enabled`; label `grafana_dashboard: "1"` (value `observability.dashboard.labelKey`/`labelValue`) | off |

Not in this chart and not in the first deploy: Prometheus, Alertmanager, Loki, Grafana, an OTLP collector, alert rules. "Own stack" means a separately installed, documented set (for example kube-prometheus-stack plus Loki and Alloy in a `monitoring` namespace) that the infra project will own; until it exists, `kubectl logs`, `kubectl top` and the probes are the observability. The app does not care which stack scrapes it.

## 7. Image

`ghcr.io/<owner>/rwx` (value `image.repository`), one image with the frontend inside, linux/amd64 only (the VPS is x86). Tags: `X.Y.Z` and `X.Y` on a release tag `vX.Y.Z`, `edge` and `sha-<7>` on a push to `main`. Production pins a release tag or a digest (`image.tag`, `image.digest`); `latest` is not published. OCI labels `org.opencontainers.image.{source,version,revision,created}`. The package is public, so the chart has no `image.pullSecrets` value. A package GitHub creates on the first push is private even in a public repository: make it public (GitHub, Packages, `rwx`, Package settings) before the first deploy, or the pod stays in `ImagePullBackOff`. A private package would need `image.pullSecrets` added to the chart (a contract change).

## 8. Labels and selectors infra can rely on

- All chart objects: `app.kubernetes.io/{name=rwx,instance=<release>,version=<app version>,part-of=rwx,managed-by=Helm}`; pods add `app.kubernetes.io/component` = `app`, `postgres` or `backup`.
- Namespace labels the chart's NetworkPolicies select (values, defaults): ingress controller namespace `ingress.controllerNamespaceLabels` (default `kubernetes.io/metadata.name: kube-system`, which is where k3s keeps Traefik); monitoring namespace `observability.namespaceLabels` (default `kubernetes.io/metadata.name: monitoring`). Both are only names of existing standard labels, no custom labeling is required of infra.
- NetworkPolicy (`networkPolicy.enabled`, default true): app ingress from the ingress namespace on 8080 and from the monitoring namespace on 8081; Postgres (embedded) ingress only from app and backup pods; egress is not restricted in v1 (the app calls Open Library, TMDb and GitHub). kind's default CNI (kindnet in kind v0.33.0) does enforce them, and the kind smoke asserts the allow and deny cases; the runbook has the manual check for the real cluster. App rules: 8080 from the namespace selected by `ingress.controllerNamespaceLabels`, 8081 from the one selected by `observability.namespaceLabels`; `networkPolicy.enabled=false` renders none. The default `monitoring` namespace does not exist until a stack is installed, so until then 8081 is reachable by `kubectl port-forward` only.

## 9. Constraints the platform must respect

- Single replica until two things exist: the shared data-source rate limiter (DS-B16, blocked on owner approval) and a lock for the Push scheduler (Phase 9). Two replicas today would double every rate limit and, once Push exists, send reminders twice.
- Migrations are append-only from the first real deploy; before it V001 is edited in place, so a rehearsal database may be wiped, a production one never.
- A Postgres major upgrade (18 to 19) is a dump and restore, not an in-place change, in embedded mode.
- Embedded RPO is up to 24 hours (daily dump, no WAL archiving); that is the accepted level for this app.

## 10. What goes where when the infra project is extracted

Stays in this repo: the app, the chart (consuming sections 2 to 8 through values), the image and its CI, `ci/values-*.yaml`, runbooks for the app (deploy, rollback, restore of its database), this contract. Moves to the infra repo: cert-manager and `ClusterIssuer`s, the ingress controller, the monitoring stack and its dashboards' hosting, a shared Postgres with its provisioning and backups (then external mode here, `backup.enabled=false`), bucket and lifecycle management, NetworkPolicy defaults, namespace creation and labels, secret management tooling, node-level concerns (k3s upgrades, reboots, disk). The contract file is then copied or linked from there; a change to a section is a change to both.
