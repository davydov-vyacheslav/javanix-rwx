# platform Specification (delta: ops-helm-chart)

## MODIFIED Requirements

### Requirement: Health and reachability
Liveness and readiness SHALL be provided by Spring Boot Actuator: `GET /actuator/health`, `/actuator/health/liveness` and `/actuator/health/readiness`, without authentication. When a separate management port is configured (`MANAGEMENT_SERVER_PORT`, set by the Helm chart to 8081) they are served only there; otherwise on the application port. There SHALL be no application ping endpoint. The client does not depend on the health endpoint. Health responses SHALL NOT expose secrets or configuration values.

#### Scenario: Healthy
- **WHEN** the app and database are up
- **THEN** `GET /actuator/health` on the management port (the application port when none is configured) returns 200 with status `UP`

#### Scenario: Database down
- **WHEN** the database is unreachable
- **THEN** readiness reports `DOWN` with 503 while liveness stays `UP`

#### Scenario: No ping endpoint
- **WHEN** a client requests `/api/v1/ping`
- **THEN** the response is 404 `application/problem+json`

### Requirement: Schema management
Flyway SHALL apply migrations on startup into the configured schema (`rwx.db.schema`, default `public`) with its history table in that schema, starting from the baseline `V001__initial_schema.sql`; `V001` MAY be edited in place until the first deploy (no `V002` before then); from the first deploy on, migrations SHALL be append-only (applied files are never edited); Hibernate SHALL only validate the schema, never generate it. Migrations SHALL NOT create extensions, schemas or roles, grant privileges, qualify names with `public`, or need superuser rights.

#### Scenario: Fresh database
- **WHEN** the app starts against an empty database
- **THEN** all migrations are applied in order and the app becomes ready

#### Scenario: Schema mismatch
- **WHEN** an entity does not match the migrated schema
- **THEN** startup fails on validation

## ADDED Requirements

### Requirement: Database schema isolation
The app SHALL run as an ordinary database role (not superuser, without rights to create objects in `public`) that owns the schema named by `rwx.db.schema`. Every pooled connection SHALL have that schema as its current schema; Flyway (history table included), Hibernate and Spring Session JDBC SHALL use it; the app SHALL NOT create the schema and SHALL fail at startup when it is missing; nothing SHALL be created in `public` unless that is the configured schema. Flyway SHALL use its own optional connection settings (`spring.flyway.url`, `user`, `password`, set from the environment as `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD`; default: the runtime ones) so a connection pooler can be added to runtime traffic later; the Hikari pool size SHALL be configurable.

#### Scenario: Restricted role, non-public schema
- **WHEN** the app starts against a database where role `rwx_app` (no superuser, not the database owner) owns schema `rwx` and has no rights on `public`, with `rwx.db.schema=rwx`
- **THEN** startup succeeds, the Flyway history table, the V001 tables and `spring_session` are in `rwx`, a sign-in and writes work, and no relation created by the app exists in `public`

#### Scenario: Schema missing
- **WHEN** the configured schema does not exist
- **THEN** startup fails with PostgreSQL's `schema does not exist` error and nothing is created in `public`

#### Scenario: Separate migration connection
- **WHEN** `spring.flyway.url`, `user` and `password` are set
- **THEN** migrations run on that connection and the runtime pool uses the datasource settings

### Requirement: Management port and observability endpoints
When `MANAGEMENT_SERVER_PORT` is set, the whole actuator (`health/**`, `info`, `prometheus`) SHALL be served on that port without authentication and the application port SHALL answer 404 `application/problem+json` for `/actuator/**`; the application API SHALL NOT be served on the management port (a request to `/api/**` there is answered 401, never with data). When it is not set, `/actuator/health/**` stays public on the application port and every other actuator path requires authentication. `/actuator/prometheus` SHALL expose Prometheus text metrics (JVM, process, HTTP server, Hikari) tagged `application` and `version`; `/actuator/info` SHALL carry the build version, time and commit under `build.*` (`build.version`, `build.time`, and the commit from the `gitSha` build property). Exposed endpoints are `health`, `info` and `prometheus` only.

#### Scenario: Scrape without session
- **WHEN** Prometheus requests `/actuator/prometheus` on the management port
- **THEN** it receives 200 with metrics including `jvm_memory_used_bytes{application="rwx"}`

#### Scenario: Not on the public port
- **WHEN** a client requests `/actuator/prometheus` on the application port while a management port is configured
- **THEN** the response is 404 `application/problem+json`

#### Scenario: API not on the management port
- **WHEN** a client requests `/api/v1/me` on the management port
- **THEN** it is not served: the response is 401 (the management port has no API and no session), and no data is returned

### Requirement: Structured logs and optional tracing
When `logging.structured.format.console` is set (the chart sets `ecs`), the app SHALL write one JSON object per line to standard output and no log file (the startup banner is off for that reason); without it logs are plain text. Logs SHALL NOT contain secrets, license keys, provider keys, tokens or user query text above DEBUG. The app SHALL send traces only when an OTLP endpoint is configured and SHALL NOT attempt any connection otherwise.

#### Scenario: JSON logs
- **WHEN** the app runs with the structured format enabled and serves a request
- **THEN** every line it writes to standard output parses as a JSON object

### Requirement: Build version
The application version SHALL be a build input (`-PappVersion` for the jar, `VITE_APP_VERSION` for the frontend, the same value from `deploy/ci/version.sh`): `X.Y.Z` on a release tag `vX.Y.Z`, otherwise `X.Y.Z-<n>-g<sha>` of the last tag (`0.0.0-<count>-g<sha>` before any tag). It SHALL appear in `/actuator/info`, in the metric tag `version`, in the image labels and as a muted version line at the bottom of Settings (not in the "App" row, which renders only when the app is installable); a development build shows `dev`. No API endpoint carries it.

#### Scenario: Tagged build
- **WHEN** the image is built from tag `v1.2.3`
- **THEN** `/actuator/info` reports `1.2.3` and Settings shows `1.2.3`

### Requirement: Container image
The release SHALL be one `linux/amd64` image with the frontend inside, running as the numeric non-root user 10001, able to run with a read-only root filesystem and a writable `/tmp`, exposing 8080 (application) and 8081 (management), labelled with the OCI source, version, revision and creation time, and published to GHCR by CI on pushes to `main` (`edge`, `sha-<7>`) and on tags `vX.Y.Z` (`X.Y.Z`, `X.Y`), never from a pull request. The app SHALL shut down gracefully on SIGTERM (`server.shutdown=graceful`, the chart gives the pod a 45 s grace period) so that in-flight requests finish during a deploy.

#### Scenario: Pull request build
- **WHEN** CI runs for a pull request
- **THEN** the image is built and nothing is pushed

### Requirement: Deployment packaging
The Helm chart `deploy/helm/rwx` SHALL be cluster-agnostic (ingress class, ClusterIssuer name and storage class from values; no controller-specific kinds or annotations in templates), SHALL run one replica with the `Recreate` strategy (`values.schema.json` rejects more), SHALL reference secrets by name and never hold real secret values outside CI values, and SHALL implement the contract in `docs/infra-contract.md`. `postgresql.mode=embedded` (default) SHALL run PostgreSQL as a StatefulSet in the chart with a daily `pg_dump --format=custom` CronJob uploading to S3-compatible storage with credentials from a Secret; `postgresql.mode=external` SHALL create no database objects and no backup job by default and consume a Secret with the connection settings. Observability objects (ServiceMonitor, dashboard) SHALL be off by default and no monitoring stack SHALL be part of the chart.

#### Scenario: More than one replica
- **WHEN** the chart is installed with `replicaCount: 2`
- **THEN** `helm` rejects the values against `values.schema.json`

#### Scenario: Embedded install
- **WHEN** the chart is installed in a cluster with default values and dummy secrets
- **THEN** the app becomes ready, the database is reachable only from the app and backup pods, and a backup Job completes against an S3-compatible endpoint

#### Scenario: External install
- **WHEN** the chart is installed with `postgresql.mode=external` and a Secret for a provisioned role and schema
- **THEN** no Postgres workload is created and the app starts with all its tables in the configured schema

#### Scenario: Verified restore
- **WHEN** the newest dump is restored into a clean database following `docs/runbooks/db-restore.md`
- **THEN** every table has the row count of the source and the app starts and signs a user in
