# External PostgreSQL

Run RWX against a PostgreSQL server the chart does not manage (`postgresql.mode: external`). Contract: `docs/infra-contract.md` section 2. Target version: PostgreSQL 18.

Limits that apply as everywhere: one node, one app replica, RPO 24 h, no point-in-time recovery from this chart. In external mode the chart renders no Postgres objects and no backup objects. `backup.*` values are ignored, even with `backup.enabled=true`: whoever runs the server owns its backups (and the restore, see `docs/runbooks/db-restore.md` for the dump format the embedded mode produces).

## 1. What the chart renders

`helm template` with `postgresql.mode=external` gives the app Deployment, ConfigMap, Services, Ingress and the app NetworkPolicy; no StatefulSet, no Postgres Secret or ConfigMap, no CronJob. `db.existingSecret` is required (the values schema rejects an empty one); the chart never creates the DB Secret in this mode. The server must be reachable from the namespace: the app NetworkPolicy leaves egress open, so only your own firewall or policy decides.

## 2. Provision the database (once)

Run as the administrative role of the server (superuser, or a role with `CREATEROLE` and `CREATEDB`). The SQL is the same in intent as the embedded init script in `deploy/helm/rwx/templates/postgres-configmap.yaml`. Passwords come from environment variables, not from the command line or the file.

```sh
export RWX_APP_PASSWORD='...'            # generate it, keep it only for the Secret below
psql "host=<host> port=5432 dbname=postgres user=<admin role> sslmode=require" -v ON_ERROR_STOP=1 -f provision.sql
```

`provision.sql`:

```sql
\getenv app_password RWX_APP_PASSWORD

CREATE ROLE rwx_app LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE rwx;                             -- owned by the admin role running this, never rwx_app; or use an existing shared database
\c rwx
REVOKE ALL ON DATABASE rwx FROM PUBLIC;
GRANT CONNECT ON DATABASE rwx TO rwx_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;         -- default since PostgreSQL 15, stated for older servers
CREATE SCHEMA rwx AUTHORIZATION rwx_app;         -- rwx_app owns only this schema
ALTER ROLE rwx_app IN DATABASE rwx SET search_path = rwx;
```

Why the database is not owned by `rwx_app`: since PostgreSQL 15 the database owner can create objects in `public`, so an app-owned database would not be isolated by privileges. If `CREATE SCHEMA ... AUTHORIZATION rwx_app` fails with "must be able to SET ROLE" on a managed server whose admin is not a superuser, run `GRANT rwx_app TO <admin role> WITH SET TRUE;` first.

The schema name is a chart value, `db.schema` (default `rwx`, exported as `RWX_DB_SCHEMA`; lowercase letters, digits, underscore). Use the same name in the SQL and in the values. The app never creates the schema, role or extension: a missing schema fails startup (Flyway has `create-schemas: false`). No extension is needed.

### Least-privilege variant (optional)

A migration role owns the schema and runs Flyway; the runtime role can only read and write rows. Replace the `rwx_app` lines above with:

```sql
\getenv migrator_password RWX_MIGRATOR_PASSWORD

CREATE ROLE rwx_migrator LOGIN PASSWORD :'migrator_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
-- rwx_app created as above
GRANT CONNECT ON DATABASE rwx TO rwx_migrator, rwx_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA rwx AUTHORIZATION rwx_migrator;
GRANT USAGE ON SCHEMA rwx TO rwx_app;
ALTER DEFAULT PRIVILEGES FOR ROLE rwx_migrator IN SCHEMA rwx
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO rwx_app;
ALTER DEFAULT PRIVILEGES FOR ROLE rwx_migrator IN SCHEMA rwx
  GRANT USAGE, SELECT ON SEQUENCES TO rwx_app;
ALTER ROLE rwx_app IN DATABASE rwx SET search_path = rwx;
ALTER ROLE rwx_migrator IN DATABASE rwx SET search_path = rwx;
```

The default privileges apply to tables the migrator creates later, so every future migration is covered. In the Secret, `username` and `password` are `rwx_app`, the three `migration-*` keys are `rwx_migrator`. This is not the default: the single role is simpler and the schema is already the boundary.

## 3. Build the Secret

Keys (contract 2.1): `jdbc-url`, `username`, `password` are required; `migration-jdbc-url`, `migration-username`, `migration-password` are optional and belong to Flyway only. Set the three `migration-*` keys together or none: Flyway falls back to the datasource connection for whatever is missing, and a URL without a user is not a combination to rely on. The URL has no credentials and no `currentSchema`.

```sh
kubectl -n rwx create secret generic rwx-db \
  --from-literal=jdbc-url='jdbc:postgresql://<host>:5432/rwx?sslmode=require' \
  --from-literal=username=rwx_app \
  --from-literal=password="$RWX_APP_PASSWORD"
```

With the least-privilege variant add:

```sh
  --from-literal=migration-jdbc-url='jdbc:postgresql://<host>:5432/rwx?sslmode=require' \
  --from-literal=migration-username=rwx_migrator \
  --from-literal=migration-password="$RWX_MIGRATOR_PASSWORD"
```

Values for the release (add the usual host, issuer and GitHub settings from `docs/runbooks/deploy.md`):

```yaml
postgresql:
  mode: external
db:
  existingSecret: rwx-db
  schema: rwx
  poolSize: 5
```

The chart maps the keys to `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` and `SPRING_FLYWAY_URL/USER/PASSWORD` (the `migration-*` ones with `optional: true`, so an absent key leaves the variable unset), plus `RWX_DB_SCHEMA` and `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` from the ConfigMap. After changing the Secret, restart the pod (`kubectl -n rwx rollout restart deployment/<release>`): environment variables are read at start.

## 4. Pooler notes

The chart does not need a pooler; the Hikari pool (`db.poolSize`, default 5) is the whole connection budget of the app, plus one short Flyway connection at startup. If the server sits behind PgBouncer (or another pooler):

- Transaction pooling breaks Flyway: it takes a session-level advisory lock. Point `migration-jdbc-url` at the server directly (port 5432, not the pooler's), and set all three `migration-*` keys.
- Transaction pooling breaks server-side prepared statements, which the PostgreSQL JDBC driver uses after five executions of a statement. Put `prepareThreshold=0` in the runtime `jdbc-url`: `jdbc:postgresql://<pooler>:6432/rwx?sslmode=require&prepareThreshold=0`.
- Session pooling has neither problem.
- Keep `db.poolSize` below the pooler's per-database pool size, and the server's `max_connections` above all pools together.

## 5. Install and verify

```sh
helm upgrade --install rwx deploy/helm/rwx -n rwx -f values-vps.yaml --atomic --timeout 5m
kubectl -n rwx get deploy,pods -l app.kubernetes.io/instance=rwx
```

Expected: the pod becomes Ready (probes on 8081). Then:

```sh
# no Postgres or backup objects from the chart
kubectl -n rwx get statefulset,cronjob -l app.kubernetes.io/instance=rwx      # No resources found
# Flyway ran in the schema and nothing sits in public
psql "host=<host> dbname=rwx user=<admin role> sslmode=require" -c \
  "SELECT table_schema, count(*) FROM information_schema.tables WHERE table_schema IN ('rwx','public') GROUP BY 1"
psql "host=<host> dbname=rwx user=<admin role> sslmode=require" -c \
  "SELECT version, success FROM rwx.flyway_schema_history"
# which connection Flyway used, in the app log
kubectl -n rwx logs deploy/rwx | grep -i flyway
```

Expected: tables only in `rwx` (the V001 tables, `spring_session` and `flyway_schema_history`), none in `public`, every history row `success = t`. A startup failure naming a missing schema means the provisioning SQL was not run against this database or `db.schema` differs from the SQL; `permission denied for schema rwx` means the role in the Secret does not own or cannot use it. Fix the cause and restart the pod; nothing needs cleaning up in the database after a failed first start (Flyway's first migration is transactional).

## 6. Rollback

`helm rollback` is fine only if no migration ran between the two revisions; after a forward migration roll forward or restore from a dump (`docs/runbooks/db-restore.md`). Dropping the release does not touch the external database; to remove the data, `DROP SCHEMA rwx CASCADE` as the admin role, then drop the roles.
