# Change: ops-helm-chart

## Why
Phase 6 "Ops / CI". The app must be deployable to a real HTTPS URL (iPhone PWA and push checks need one), backed up, observable at a minimum level, and built and published by CI with a version that says what is running. Owner decisions of 2026-11-21 (this conversation, settled):

1. Production target: k3s on one VPS, OVH VPS-3 (12 GB RAM, x86, so a single amd64 image). Several other Java projects will share the node later. No HA: downtime on a node reboot or a k3s upgrade is accepted, and so is a few seconds of downtime per deploy. The chart is cluster-agnostic (ingress class, ClusterIssuer name, storage class come from values; no k3s or Traefik specifics in templates); kind is used for local and CI chart tests only. DNS is external (A record).
2. One chart, one switch: `postgresql.mode = embedded | external`. Embedded (default, the VPS): StatefulSet Postgres in the chart, no operator, daily `pg_dump` CronJob to S3-compatible storage (OVH Object Storage), verified restore as the exit criterion. External: someone else's server, the app owns one schema and needs no superuser and no rights on `public`.
3. Observability, minimal at first deploy: the app emits a contract (Prometheus endpoint, JSON logs, optional OTLP, optional ServiceMonitor and dashboard); the stack is not in this chart.
4. A shared-infra project may appear later; it is not designed now. This change writes the contract between app and infra instead.
5. CI: version from git tags, stamped into the image and the app, one image to GHCR, plus a kind-based chart smoke test.
6. DS-B16 (multi-replica data-source rate limiter) stays in the phase as a separate task, BLOCKED on owner approval.

## What changes
- Backend (small): the database schema is configurable and the app works as a plain role in a non-public schema (Flyway `schemas`/`default-schema`, history table in it, Hibernate `default_schema`, Hikari `schema`, so Spring Session tables land there too); separate Flyway connection settings; Hikari pool size configurable; Prometheus metrics, `info` and health on a separate management port; JSON logs switch; optional OTLP; build version from a Gradle property. Integration test: the app against a non-public schema with a restricted role (Testcontainers).
- Frontend (tiny): the version as a muted line at the bottom of Settings, stamped at build time (no API change).
- Image: numeric non-root user, OCI labels, version build args.
- CI: version job, publish to GHCR (main and tags, never on pull requests), `helm lint` and `kubeconform`, kind smoke test of both Postgres modes.
- Chart `deploy/helm/rwx`: app Deployment (Recreate, 1 replica enforced by `values.schema.json`), Service, Ingress, Secrets by reference, embedded Postgres StatefulSet, pg_dump CronJob, NetworkPolicies, optional ServiceMonitor and dashboard ConfigMap.
- Runbooks: deploy and rollback, DB restore (with the verified restore), external-mode provisioning.
- A compose file that pulls the image from GHCR for stable testing (TODO item), small.
- Documents: `docs/infra-contract.md` (done with this proposal), ROADMAP phase 6 and Deploy rows, CLAUDE.md deploy line.

## Where things live (this repo vs the future infra repo)
This repo keeps the app, its chart, the image, CI, the kind test values, the app runbooks and the contract. A future infra repo would own cert-manager and ClusterIssuers, the ingress controller, the monitoring stack, a shared Postgres (consumed here as `external`) with its backups, buckets and lifecycles, secret tooling, node maintenance. Today the operator does those by hand on the VPS, documented in `docs/runbooks/deploy.md` as prerequisites that match the contract sections one to one. Extraction needs no app or chart change, only the contract file moving or being linked (contract section 10).

## Impact
Capability `platform` (delta in `specs/platform/spec.md`): management port and health, observability, schema isolation, build version, image, deployment packaging. No OpenAPI change, no migration (V001 untouched: it has no `CREATE EXTENSION`, no schema-qualified name, no `GRANT`, `gen_random_uuid()` is core since PostgreSQL 13), no behavioural change visible to users but the version line. New backend dependencies, to be approved with this proposal: the Prometheus registry (`micrometer-registry-prometheus`) and, only if the owner wants traces, the OpenTelemetry exporter starter; both are first-party Boot/Micrometer. Not new here: Bucket4j (task O14, blocked).

## Non-goals
Prometheus, Loki, Grafana, Alertmanager, collectors, alert rules (shared-infra, later); CloudNativePG or any Postgres operator, WAL archiving and PITR (RPO is 24 h and accepted); PgBouncer (only kept possible); HA, multiple replicas, autoscaling; multi-arch images; an automatic deploy from CI (decision pending, design section 12); a staging environment; image scanning, CodeQL, ZAP, dependency audit and secret scanning (Security phase 9: it adds them to the CI built here); the license key and TMDb key encryption and the `crypto-keys` Secret format (phase 9, only the Secret key name is reserved); VAPID keys and the push scheduler lock (phase 10, key names reserved); the SchemaSpy data-model artifact (TODO, stays parked: not needed to run the app); compose changes besides the GHCR file.

## Open questions for the owner
Collected in `design.md` section 14 with recommendations; the blocking one is the DS-B16 approval (section 13).
