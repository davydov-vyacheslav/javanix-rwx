# Design: ops-helm-chart

Status 2026-11-21: tasks O1-O14 implemented; O15 blocked; the VPS rehearsal (exit criterion 3) is open. Sections below are reconciled with the built chart; where the build differs from the first design it is said in place.

Companion: `docs/infra-contract.md` (the names, keys and values; this file gives the reasons and the app-side design).

## 1. Constraints and non-negotiables

- One VPS (OVH VPS-3, 12 GB, x86), k3s, shared with other Java projects later. Single failure domain: node reboot or k3s upgrade means downtime, stated and accepted. A deploy takes a few seconds of downtime (strategy `Recreate`, section 5).
- Cluster-agnostic chart: no `traefik.io` CRDs, no k3s class names, no local-path assumptions in templates. Anything cluster-specific is a value with a documented default for k3s in `docs/runbooks/deploy.md` (not in the chart).
- Two Postgres modes, one switch, the app cannot tell which one it is in.
- The app emits observability, it does not host it.
- V001 is still editable until the first real deploy. Nothing here needs a migration.

## 2. Chart layout and values (shape, not templates)

```
deploy/helm/rwx/
  Chart.yaml            version/appVersion 0.0.0 in the tree (stamping at package time is open, task O16)
  values.yaml           documented defaults
  values.schema.json    replicaCount <= 1, postgresql.mode enum, required keys per mode
  ci/values-kind.yaml   dummy secrets, small resources, ingress off
  templates/            app (deployment, service, ingress, configmap), db secret,
                        postgres (statefulset, service, secret) if embedded,
                        backup (cronjob) if embedded and backup.enabled,
                        networkpolicy, servicemonitor, dashboard, NOTES.txt
```

Top-level value groups: `image`, `app` (host, datasourceContact, javaOpts, resources, existingSecret), `db` (schema, poolSize, existingSecret), `postgresql` (mode, embedded: image, storageClass, size, resources; external: nothing but the Secret), `ingress`, `backup`, `observability`, `networkPolicy`, `secrets.create` (CI only; the schema requires `secrets.ci=true` with it). The full list is in the contract; implementers add no other knob (REVIEW_LESSONS 8: no speculative config).

Templating rules: one `_helpers.tpl` for labels and names; no sub-charts (no Bitnami dependency: its licence and image-policy changes make it a liability, and a StatefulSet is 60 lines); no Helm hooks (Flyway runs in the app at startup); `helm template | kubeconform` in CI.

## 3. The two Postgres modes

| | embedded (default) | external |
|---|---|---|
| Server | StatefulSet `postgres:18`, 1 replica, PVC from `postgresql.embedded.storageClass`/`size` | not ours |
| Provisioning | image entrypoint creates the database owned by the administrative role (`postgres`, password in the generated Secret `<release>-postgresql-admin`, key `password`, kept on uninstall, no `existingSecret`, used only by the image entrypoint and by an operator running `psql` in the pod); the chart's init SQL creates role `rwx_app` (from the generated DB Secret), revokes all on the database from `PUBLIC` and grants `CONNECT` to `rwx_app`, revokes `public` schema rights, and creates schema `rwx` owned by the app role | operator runs the SQL in contract 2.2 |
| App credentials | generated Secret `<release>-db` (kept on uninstall), or `db.existingSecret` | `db.existingSecret` required (schema rejects otherwise) |
| Backups | CronJob, on by default | off by default |
| NetworkPolicy | Postgres reachable only from app and backup pods | not ours |
| Major upgrade | dump and restore | not ours |

Why a StatefulSet and not CloudNativePG: one instance, downtime accepted, an operator is a second moving part to upgrade on a shared node, and the only thing it would buy that matters (PITR) is not a requirement; daily dump to off-box storage meets the stated RPO of 24 h. If PITR or a second consumer appears, that is the moment for the infra project and `external` mode: the app does not change. This resolves the ROADMAP open item "CloudNativePG vs external".

Embedded and `db.existingSecret`: the init script runs only on an empty data directory (image entrypoint) and reads the app password from the Secret then; changing that Secret's password later does not change the role, rotating needs `ALTER ROLE rwx_app PASSWORD ...` inside Postgres plus the Secret edit. The backup job connects as `rwx_app` (it owns the schema), so the admin credential is not in that pod.

Embedded details: `PGDATA` lives under the PostgreSQL 18 image layout (`/var/lib/postgresql/18/docker`, mount at `/var/lib/postgresql` as compose already does); `securityContext.fsGroup` for the volume; readiness `pg_isready`; `postgresql.conf` knobs only through a small ConfigMap with conservative `shared_buffers` and `max_connections` (the app needs 5 plus Flyway 1 plus the backup job 1; default 30); `terminationGracePeriodSeconds` 60; PVC is not deleted on `helm uninstall` (default StatefulSet behaviour, kept on purpose).

## 4. App-side schema isolation (external mode requirements)

Goal: run as a non-superuser in a schema that is not `public`, and put nothing in `public`.

| Concern | Setting | Notes |
|---|---|---|
| Schema name | `rwx.db.schema` (env `RWX_DB_SCHEMA`), default `public` | default keeps compose, dev and every existing test unchanged; the chart always sets `rwx` in both modes so the production path is the tested one |
| Connection search_path | `spring.datasource.hikari.schema: ${rwx.db.schema}` | `Connection.setSchema` on every pooled connection; covers Spring Session JDBC, which uses unqualified table names, and the future Bucket4j table |
| Flyway | `spring.flyway.schemas` and `default-schema` = the schema, `create-schemas: false`, `table: flyway_schema_history` in it | Flyway never creates the schema; if absent, startup fails with PostgreSQL's own message (`schema "x" does not exist`, raised by Hikari `setSchema` or Flyway `schemas`), nothing is created in `public` |
| Hibernate | `spring.jpa.properties.hibernate.default_schema` = the schema | needed for `ddl-auto: validate` to look in the right schema |
| Flyway connection | `spring.flyway.url/user/password`, default to the datasource's | filled from the optional `migration-*` Secret keys; direct connection, see section 5 |
| V001 content | unqualified names, no `CREATE EXTENSION`, no `CREATE SCHEMA`, no roles, no `GRANT` | checked 2026-11-21: `gen_random_uuid()` is core (PostgreSQL 13+). Rule for later migrations: no extension, no `public.` qualification, no superuser operation; a migration that needs one is an owner-level decision and an infra provisioning step |
| Role privileges | `CONNECT` on the database (not its owner: the owner can create in `public` since PostgreSQL 15), `USAGE, CREATE` on its own schema, nothing on `public` | `COMMENT ON` works for the owner |

Rejected: putting `currentSchema` in the JDBC URL (it works but splits one setting over a Secret and the code, and Flyway would need it too); `ALTER ROLE ... SET search_path` as the only mechanism (the operator may forget it; kept as defence in depth in the contract SQL, not relied on).

Integration test (Testcontainers, a dedicated test class with its own container, task O1): create `rwx_app` NOSUPERUSER, a database owned by another (admin) role, schema `rwx` owned by `rwx_app`, `REVOKE ALL ON SCHEMA public FROM PUBLIC`; start the app context against it with `rwx.db.schema=rwx`; assert: startup succeeds, `flyway_schema_history` and every V001 table including `spring_session` are in `rwx`, `public` holds no relation created by the app (query `pg_class`), a sign-in through the existing test helper plus one write per module works (so Hibernate, JPA and sessions all hit the right schema), and a second start is a no-op. Negative case: pointing the role at a database without its schema fails at startup instead of creating objects in `public`. Behaviour asserted once, on real Postgres (REVIEW_LESSONS 16).

## 5. Pooling, memory, replicas, strategy

- No PgBouncer. Hikari `maximum-pool-size` from `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` (chart default 5; Spring's default 10 is wasted on this load). Risk recorded: adding a transaction-mode pooler later breaks (a) Flyway's session advisory lock, solved by the separate direct `migration-*` connection, and (b) server-side prepared statements, solved by `prepareThreshold=0` in the runtime URL; session-pooling mode has neither problem.
- JVM: the image sets `-XX:MaxRAMPercentage=75` today; the chart default is 70 through `JAVA_TOOL_OPTIONS` (`app.javaOpts`) because metaspace, threads and direct buffers need the rest. Requests 512Mi / 250m CPU, limit 768Mi, no CPU limit (CPU limits throttle JVM start-up). Sizing is a starting point; the first deploy reads `kubectl top` and adjusts the values. Embedded Postgres: request 256Mi, limit 512Mi.
- Replicas fixed at 1 by `values.schema.json` (maximum 1) until DS-B16 and the Phase 10 scheduler lock exist. Strategy `Recreate`: with `RollingUpdate` two instances run against one schema for a minute (double rate limits today, double scheduler later); a few seconds of downtime per deploy is cheaper than that analysis and matches the accepted no-HA stance. Once migrations are append-only, a rollback to an older image after a forward migration is not supported: rollback means "restore from dump or roll forward" (runbook).
- Graceful shutdown: `server.shutdown=graceful` is added with this change (default timeout 30 s) and `terminationGracePeriodSeconds: 45`, so a deploy does not cut an in-flight request.

## 6. Backups and the verified restore

CronJob (daily, `concurrencyPolicy: Forbid`, `backoffLimit: 2`, history 3/3): an init container `postgres:18` runs `pg_dump --format=custom --no-owner --no-acl --schema=rwx -f /backup/dump` into an `emptyDir`; the main container (`rclone/rclone`, configured by `RCLONE_CONFIG_S3_*` env from the S3 Secret and values, no config file in an image, `NO_CHECK_BUCKET` because the credential cannot create buckets) `rclone copyto`s it to `<bucket>/<prefix><yyyy>/<mm>/rwx-rwx-<utc>.dump` and then `rclone check`s the size. Two containers instead of one custom image: no image of ours to build and patch, both are official. Failed Job = visible with `kubectl get jobs`; alerting waits for the monitoring stack (the backup Job exposes no metric in v1; the runbook says to check the newest object's age weekly, and the shared-infra stack should alert on it later).

Why `--schema=rwx`: the dump is then valid for both modes and restorable into a shared server where the role does not own the database. `--no-owner --no-acl`: the restore is done by whichever role the operator uses, objects then belong to it, and the restore runs with `--role=rwx_app` into a schema that already exists and is owned by `rwx_app`. `pg_restore --schema=rwx` selects the objects of that schema but does not restore the `CREATE SCHEMA` entry, so the runbook (`db-restore.md` section 3) creates the schema first, owned by the app role; the first kind restore failed on exactly this, and the first verified restore record is in that runbook (kind, 2026-11-21).

Retention: bucket lifecycle (expire after 30 days). The job credential needs put, get and list on the bucket and no delete (a strictly put-only credential cannot run `rclone check`, which lists and reads the object back), so a compromised app namespace still cannot erase backups. Built reality: the chart has no prune step; if OVH cannot do lifecycle the fallback is the manual `rclone delete --min-age` in `docs/runbooks/deploy.md` section 10 (a prune step with a second Secret key was the original idea and is not built; decide after the rehearsal shows what OVH supports). Dumps hold plaintext license keys and TMDb keys until phase 9 and TMDb keys after it (owner decision: stored as is): the bucket is private and the credential is scoped to it. Client-side encryption of the dump is not in v1 (question 3).

Exit criterion (task O12): a runbook `docs/runbooks/db-restore.md`, executed once against a real dump from the kind or VPS environment: create a clean database and role, `pg_restore --no-owner --role=<app role> --schema=rwx --exit-on-error`, start the app against it (or run the Testcontainers-style smoke), compare row counts of every table with the source, sign in. The task records the date and the dump size in the runbook. The kind CI job (O11, O12) automates the same for regressions against an `rclone serve s3` stand-in (the backup container's own image, so no second image to pin): backup Job, restore into a second database, row counts compared.

## 7. Observability the app emits

- Management port: `management.server.port` is read from `MANAGEMENT_SERVER_PORT`; unset (compose, dev, tests) everything stays on 8080 as today; the chart sets 8081. With a separate port the actuator moves entirely there: `health/**`, `info`, `prometheus` without authentication, and the app port answers 404 problem for `/actuator/**`. Built behaviour: the management chain does not carry the API, and `/api/**` on 8081 answers 401 (not 404); the smoke accepts 401 or 404, and the platform spec says no data is served there. Without a separate port nothing changes: `/actuator/health/**` public, the rest authenticated. This promotes the TODO item "actuator on a separate management port" from low priority to required: `/actuator/prometheus` must be scrapable without a session, and a cluster-agnostic chart cannot hide a path from a public ingress in a controller-neutral way. Mechanism (security chain on the management context) is a spike inside task O2 with a `RANDOM_PORT` test that asserts: 8080 has no `/actuator`, 8081 serves health, info and prometheus, `/api/**` is not reachable on 8081.
- Metrics: `micrometer-registry-prometheus`, exposure `health,info,prometheus`, `management.metrics.tags.application=rwx` and `version` from build info. No custom business metrics in v1 (rule 8); JVM, HTTP server, Hikari and the outbound `RestClient` timers come with Boot.
- Logs: Boot structured logging, `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` set by the chart; `dev` profile keeps plain text. The existing rule (no secrets, no keys, no queries above DEBUG) is unchanged; a test asserts one log line of a request parses as JSON.
- Traces: off unless Boot's OTLP properties (`OTEL_EXPORTER_OTLP_ENDPOINT`) are set. The exporter dependency (Boot's OpenTelemetry starter; the implementer confirms the Boot 4 module name) needs owner approval and nothing consumes traces yet, so the recommendation is not to add it in the first deploy; the env contract stays reserved. Task O2 shipped metrics, logs and info. OTLP is not implemented (deferred with the starter, owner decision 4): the chart has no `observability.otlp.endpoint` value; the env name stays reserved for the day a collector exists.
- ServiceMonitor and dashboard: plain templates behind toggles, no operator CRD check at install (`.Capabilities.APIVersions.Has` guard so enabling it on a cluster without the CRD fails loudly with a message, not a cryptic error). One dashboard JSON (JVM heap, HTTP rate/latency/5xx, Hikari, uptime) authored by hand and checked in; it is test-loaded by nobody and may rot, so it is optional and last (task O10).
- "Own stack" (documented, out of first deploy): a separately installed kube-prometheus-stack (Prometheus, Alertmanager, Grafana) plus Loki with Alloy or Promtail in namespace `monitoring`, installed with its own Helm release and values under the future infra project. The contract's selectors are what it needs. Until then: `kubectl logs`, `kubectl top`, `kubectl get events` and the probes.

## 8. Version, CI and publishing

Version source: git tags `vX.Y.Z` (first tag `v0.1.0`, matching the current Gradle version). Computed once by a script `deploy/ci/version.sh` (single definition used by CI and by local builds): on a tag, `X.Y.Z`; otherwise `git describe --tags --long` reshaped to `X.Y.Z-<n>-g<sha>` of the last tag, or `0.0.0-<count>-g<sha>` before any tag (so a Docker tag, which cannot contain `+`, and SemVer stay valid). Checkout with `fetch-depth: 0`.

Stamping: Docker build arg `APP_VERSION` and `GIT_SHA`; Gradle `-PappVersion=` (build.gradle.kts reads it, falls back to `0.1.0-SNAPSHOT`; `buildInfo()` then carries it to `/actuator/info` as `info.build.version` and `info.build.time`, with the commit from `-PgitSha` also under `info.build.*`, not `info.git.*`; the banner is off so that every stdout line is JSON; the metric tag `version` comes from the same build info); Vite `VITE_APP_VERSION` shown as a muted line at the bottom of Settings (the "App" row renders only when the app is installable, so the version is not there; owner accepted), so the UI needs no API (frontend and backend are one image, always the same version; no OpenAPI change); OCI labels; Helm `appVersion` and the `app.kubernetes.io/version` label: NOT done by CI today (no `helm package` step; the chart stays `0.0.0`, the runbook passes `image.tag`); task O16 recommends a packaging step on tags.

Workflows (`.github/workflows/ci.yml` extended, plus `release` logic in the same file or a second one):
- Existing jobs stay. `image` job builds on every run; it pushes only when `github.event_name != 'pull_request'`: `main` pushes tags `edge`, `sha-<7>`; a `v*` tag push adds `X.Y.Z`, `X.Y` (docker/metadata-action). `permissions: packages: write` only on that job, `GITHUB_TOKEN` login to `ghcr.io`, no PAT. `linux/amd64` only. BuildKit cache stays on gha.
- `chart` job (a `changes` job with `dorny/paths-filter` decides): `deploy/ci/chart-static.sh` (helm lint, `helm template` for both modes, `kubeconform` v0.7.0 against the Kubernetes 1.34 schema, values-schema rejection checks), then it builds the image itself (`load: true`, not pushed) and runs the kind smoke `deploy/ci/chart-smoke.sh` (section 11). It does not `need` the image, backend or frontend jobs (open, O17); its path filter covers `deploy/**`, `backend/**`, `api/**` and the workflow but not `frontend/**` (open, O17); tags always run it.
- No deploy job (section 12).
- Security scanning (Trivy, CodeQL, audits, Dependabot) is added by phase 9 into these workflows; this change leaves the `image` job a place for a scan step and does not add one (avoids deciding policy, thresholds and baselines here).

## 9. Image

Changes to `deploy/docker/Dockerfile`: `USER 10001:10001` numeric (a named user cannot satisfy `runAsNonRoot` in Kubernetes), build args and OCI labels, `JAVA_TOOL_OPTIONS` default unchanged (75, chart overrides to 70), `EXPOSE 8080 8081`, `STOPSIGNAL` default. The base `eclipse-temurin:25-jre` stays (Debian based, amd64, no curl: probes are HTTP by the kubelet, so none is needed). Reproducibility: base image digests pinned later by Dependabot in phase 9.

## 10. Security posture of the deployment (what phase 9 inherits)

Pod security context as in the contract (non-root 10001, read-only root fs, drop all capabilities, RuntimeDefault seccomp, no service account token); NetworkPolicies default on (`networkPolicy.enabled`; Postgres only from app and backup; app 8080 only from the namespace selected by `ingress.controllerNamespaceLabels` (default `kube-system`), 8081 only from `observability.namespaceLabels` (default `monitoring`, which does not exist until a stack is installed, so until then 8081 is reachable by `kubectl port-forward` only)); secrets by reference, `secrets.create` only for CI values, no secret in ConfigMaps, `--set` or logs; Postgres is never exposed through a Service of type NodePort or LoadBalancer or an Ingress; the shared node means other tenants' pods can reach a ClusterIP, which is why the NetworkPolicy and the Postgres password both exist. Forwarded headers are trusted from whatever reaches 8080, hence the policy. Phase 9 adds: the `crypto-keys` Secret, scanning, and a full CSP; none is blocked by this design.

## 11. Chart tests (kind)

CI job on `ubuntu-latest` with `helm/kind-action` (install only; kind v0.33.0, node image v1.34.0), default CNI. kindnet DOES enforce NetworkPolicy in this setup (the first design assumed it cannot), so the smoke asserts it. Steps for the embedded mode: build image (already built by `image`, loaded with `kind load docker-image`), `helm install --wait` with `ci/values-kind.yaml` (dummy GitHub credentials, `secrets.create=true`, ingress off, 256Mi/384Mi), then `kubectl port-forward` (script `deploy/ci/chart-smoke.sh`, with `chart-static.sh` for the static checks): readiness 200 on 8081, `GET /` returns the login page, `GET /api/v1/me` is 401, `/actuator` on 8080 is 404, `/api/v1/me` on 8081 is 401 or 404, `/actuator/prometheus` on 8081 has a `jvm_memory_used_bytes` line, `/actuator/info` reports the version, a log line is ECS JSON, NetworkPolicy allow and deny probes (ingress namespace reaches 8080 only, other pods and namespaces are denied, Postgres only from app-labelled pods), and a `kubectl create job --from=cronjob/...-pgdump` completes against an in-cluster `rclone serve s3` pod (not MinIO), followed by a restore into a second database with equal row counts (the backup and restore regression, section 6). External mode: a plain `postgres:18` pod plays the shared server, a provisioning Job runs the first SQL block of `docs/runbooks/external-postgres.md` (extracted, not copied) to create role and schema, install with `postgresql.mode=external` and `db.existingSecret`, same smoke assertions and "no relation in `public`". Failure uploads `kubectl describe` and logs as artifacts. Estimated 6 to 8 minutes; a path filter keeps it off unrelated pull requests.

Not tested in CI (stated): real cert-manager issuance, the real ingress controller, OVH Object Storage specifics; the deploy runbook has a manual rehearsal for them.

## 12. Deploy and rollback (first version)

Manual, from the operator's machine over the kube API: `helm upgrade --install rwx deploy/helm/rwx -n rwx -f values-vps.yaml --set image.tag=X.Y.Z --atomic --timeout 5m` where `values-vps.yaml` (not in git if it holds anything sensitive; it should not) names host, ingress class, issuer, storage class, S3 endpoint and bucket, and the secrets are pre-created with `kubectl create secret`. `--atomic` rolls back a failed upgrade. Rollback of a good-but-wrong release: `helm rollback` is allowed only if no migration ran; otherwise roll forward or restore from dump (runbook). A CI deploy job needs the kube API reachable from GitHub (a public API server or a tunnel) and a kubeconfig secret, which is a larger exposure than the benefit for one operator; recommended: not now (question 2).

Rehearsal (exit criterion of the change, owner-visible): install the chart on the VPS with a throwaway database (V001 is still editable, so this is not the "first deploy" that freezes it), check HTTPS and the OAuth round trip with a real GitHub OAuth App, run the backup Job, do the restore runbook, then wipe the namespace. This is the only way to prove ingress, cert-manager and OVH storage, which kind cannot. The real first deploy remains after phase 9.

## 13. DS-B16: multi-replica rate limiter (BLOCKED)

What exists: per-user in-memory token buckets in `datasource` (search 30/min burst 10 per 10 s, details 60/min burst 20, key save 5/min burst 5) plus a per-instance outbound concurrency cap of 8 (`datasource` spec, "Rate limit"). With one replica they are exact. The chart enforces one replica, so DS-B16 is not needed to deploy.

Recommendation: keep the task in this change's `tasks.md` as BLOCKED (owner's instruction) but outside the phase exit criteria, and move the item to a trigger-based entry in `docs/TODO.md` ("before raising `replicaCount` above 1, together with the Phase 10 scheduler lock"). Reasons: nothing in the settled plan runs a second replica; the dependency adds a library, a table (V001 edit or a migration) and a database round trip on every provider call for no current benefit; and two replicas would also duplicate the Phase 10 reminder scheduler, so the replica ceiling is lifted once, for both, by one change. The owner said on 2026-11-18 to do it with the Helm chart; that reasoning (a chart invites replicas) is met by the schema ceiling, which makes the dependency a conscious step.

What the owner must approve (prepared, not decided):
1. The dependency: `com.bucket4j:bucket4j_jdk17-postgresql` (Apache-2.0, pulls `bucket4j_jdk17-core` and a JDBC-based `ProxyManager`), version pinned in the version catalog. Alternative that avoids it: a hand-written fixed-window counter table through JPA (rule 1 says platform first; but a token bucket with burst is not a one-liner) or Postgres advisory locks (worse). Or no dependency at all by leaving replicas at 1 forever.
2. Semantics, each a choice with a default proposed:
   - Same limits as today, expressed as multi-`Bandwidth` buckets (sustained rate plus burst), key `userId:bucketName`. Default: yes, unchanged numbers.
   - Refill: greedy (smooth) as the in-memory implementation behaves today vs interval refill. Default: greedy.
   - Time source: the application clock (Bucket4j default; replicas need NTP, skew shifts refill) vs the database clock. Default: database time, so replicas agree.
   - Failure mode when the database is unavailable: fail open or closed. Default: fail closed with 503 `provider_error` (the app is unusable without the database anyway).
   - `Retry-After` computation from the bucket's `estimateAbilityToConsume` (exact) instead of the current estimate. Default: yes.
   - Storage growth: one row per user and bucket, expired by Bucket4j's `expirationAfterWrite` plus a purge at startup. Default: purge rows idle longer than 1 hour.
   - The outbound concurrency cap of 8 stays per instance (it protects the instance, not the provider); not distributed.
   - Where the table lives: V001 in place if approved before the first deploy, else a new migration; always in the configured schema (section 4).
3. The cost accepted: one extra primary-key `SELECT ... FOR UPDATE` round trip per rate-limited call and a hard dependency on the database for provider calls (already true for everything else).

## 14. Open questions for the owner (max 5, with recommendations)

1. DS-B16: approve or not, and the semantics in section 13. Recommendation: do not approve now; move to a trigger (replicas above 1 or Phase 10 scheduler lock); if approved, take the defaults listed.
2. Deploy trigger: manual `helm upgrade` from your machine (runbook) vs a CI deploy job. Recommendation: manual for the first months; the kube API stays private.
3. Backups: daily at 03:17, 30 days lifecycle, private bucket, a credential with put, get and list and no delete, no client-side encryption (dumps carry TMDb keys in clear by your decision and, until phase 9, license keys). Recommendation: accept; revisit client-side encryption (rclone `crypt` or `age`) together with the phase 9 key storage review. Also confirm you can create the OVH bucket, a user limited to it, and a lifecycle rule (if OVH cannot, prune manually with the runbook command; the chart has no prune step).
4. Management port: move the whole actuator to 8081 in the chart (a platform spec change, section 7) and add the Prometheus registry; defer the OpenTelemetry starter until a collector exists. Recommendation: yes, and yes.
5. Image visibility and tags: is the GitHub repo (and so the GHCR package) public? Private means a pull secret on the VPS. Also confirm tags: `edge` and `sha-*` on main, `X.Y.Z` on `vX.Y.Z` tags, production pinned to a release tag, first tag `v0.1.0`. Recommendation: public package if the repository is public; otherwise a read-only PAT as `ghcr-pull`.

### Owner decisions, 2026-11-21

1. DS-B16: not approved now; task O15 stays BLOCKED with the trigger "before replicas above 1, together with the Phase 10 scheduler lock".
2. Deploy trigger: manual `helm upgrade` from the runbook for now. Argo CD (or Flux) is to be considered later, see `docs/TODO.md` (Infrastructure); not part of this change.
3. Backups: accepted as proposed (daily 03:17, 30 days lifecycle, private bucket, no client-side encryption; the credential wording was refined during the build to put, get and list without delete, see section 6). The owner creates the OVH bucket, the limited user and the lifecycle rule.
4. Management port: yes (actuator on 8081, Prometheus registry; OpenTelemetry deferred).
5. GHCR: the repository is public, so the package is public and no pull secret is needed; tags as proposed.
6. A `devops` agent is created (`.claude/agents/devops.md`) for tasks O5-O14.
7. Hosting: OVH VPS-3 (12 GB, x86), k3s, single node.

## 15. Risks

| Risk | Handling |
|---|---|
| Single node, one disk: loss of the node means restore from the last dump (up to 24 h of data) | stated, accepted; off-box daily dump; restore proven by the exit criterion |
| PostgreSQL 18 image layout and `PGDATA` surprises | verified by the kind test (fresh install) and the rehearsal; pin the minor version in values |
| Shared node, noisy neighbours (other Java projects) | requests and limits set; no CPU limit on the app but a memory limit; namespace ResourceQuota is infra's |
| `/actuator/prometheus` leaks if the management port is exposed by accident | separate port, never in the Ingress or the Service `ports` of the ingress-facing Service (a second Service `-metrics` carries 8081), NetworkPolicy, test that 8080 has no `/actuator` |
| Pooler added later breaks Flyway or prepared statements | separate `migration-*` settings now; documented `prepareThreshold=0`; Hikari size a value |
| External mode drifts from embedded (a privilege the restricted role lacks) | the Testcontainers restricted-role test runs on every build; the kind external job runs the chart |
| Rolling back after a forward migration | `Recreate` plus append-only migrations; runbook says roll forward or restore |
| Dashboard and ServiceMonitor rot without a consumer | optional, last, off by default |
| OVH lifecycle or S3 compatibility details differ from AWS | rclone with explicit endpoint; `rclone check`; verified in the rehearsal |
| Secrets in `values-vps.yaml` in git history | contract: only references; `secrets.create` refuses to render without `ci=true` |

## 16. Answers to the review-lessons questions

- Platform facility checked first: Boot structured logging, `management.server.port`, Hikari `schema`, Flyway `schemas`, `hibernate.default_schema`, Micrometer Prometheus registry, `spring.web` graceful shutdown, `docker/metadata-action`, `helm lint`/`kubeconform`, `rclone` and the official `postgres` image instead of a custom backup image or a hand-written uploader, no Bitnami sub-chart.
- Classes used in exactly one place: none are planned on the Java side (the work is configuration plus at most one security chain bean for the management context and one test class); `deploy/ci/version.sh` is deliberately the one definition used by CI and local builds.
- Made redundant and deleted: the compose-only `JAVA_TOOL_OPTIONS` rationale comment is replaced; the TODO items for the management port, CI version numbering, GHCR publishing, the GHCR compose file and the Helm chart are removed from `docs/TODO.md` when done; ROADMAP open item "Postgres on k3s" is closed by this design.

## 17. Settled decisions I think are wrong or need care

Nothing is wrong enough to reopen. Points to note: (a) with the chart ready in phase 6 and the first deploy after phase 9, nothing proves ingress, TLS and storage until then, hence the rehearsal in section 12 as an exit criterion; (b) the 2026-11-18 decision to build DS-B16 with the chart is made unnecessary by the single-replica decision; (c) daily dumps without PITR give a 24 h RPO, fine for this app, but the embedded mode must say so in the runbook and not suggest more; (d) "no k3s specifics in templates" is kept, and kind covers only a subset of what k3s does (real ingress and cert-manager, OVH storage), which the rehearsal covers.

## 18. Findings from the build (2026-11-21)

Open items, each with a recommendation; none blocks the rehearsal.

1. Chart version stamping: design section 8 promised it, CI does not do it. Task O16 (recommended: package on tags, artifact only).
2. HTTP to HTTPS redirect: neither the chart nor the contract provides one. On k3s the Traefik entrypoint redirect is a `HelmChartConfig` in `kube-system`, node-level and outside this chart (the chart stays cluster-agnostic). Plain HTTP with `X-Forwarded-Proto: http` would build a wrong OAuth `redirect_uri` and a non-`Secure` session cookie. Recommendation: enable the global redirect in the k3s `HelmChartConfig` as a documented platform step (contract section 4 lists it as something the platform provides), no chart change; confirm after row 16 of the rehearsal shows what the node does.
3. CI notes (O17): path filter lacks `frontend/**`, `chart` does not wait for `backend`/`frontend`, a floating `postgres:18` in the external smoke, stale `minio:9000` in `ci/values-kind.yaml`, Helm version unpinned in `azure/setup-helm`.
4. `docker-compose.ghcr.yml` uses `build: !reset null` and so needs Docker Compose 2.24 or newer; documented, accepted.
5. The first VPS entry of the "Verified restore record" in `db-restore.md` (browser sign-in, row 26 of the rehearsal) is appended during the rehearsal.
6. `observability.namespaceLabels` points at a namespace that does not exist until a stack is installed, so 8081 is reachable only by port-forward until then.
