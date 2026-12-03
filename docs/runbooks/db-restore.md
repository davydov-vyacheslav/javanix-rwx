# Database restore

RWX has no backup job and no restore procedure of its own. The database `rwx` lives in the portal's CloudNativePG cluster (`postgres`, namespace `persistence`), and backups and restores of that cluster are the portal's (`docs/infra-contract.md` section 2). This runbook says what to ask of the portal's restore and how to check the result from the RWX side. It replaces the former `pg_dump` and S3 runbook, which went with the embedded PostgreSQL (history in git).

Limits, true everywhere: one node, one app replica, no HA, downtime during a restore. As of 2026-12-02 the portal's `postgres` chart configures no backup and the portal repo has no restore document (its `TODO.md` lists the CNPG backup alerts as open): until it does, there is nothing to restore from, and the node's volume is the only copy. The recovery point and whether point-in-time recovery exists are the portal's to state; RWX promises neither. The data holds TMDb API keys in clear text and, until the Security phase (9) encrypts them, license keys in clear text: whoever holds a backup can read them.

## 1. Restore (portal side)

Follow the portal's CNPG restore procedure (a recovery into a new cluster or database from the cluster's backup, defined in the portal repo, `infrastructure/`). Constraints RWX puts on it:

- The target is database `rwx` owned by role `rwx`, schema `public`; the role password is the one in Secret `pg-rwx` (and `rwx-db`).
- Stop the app first so nothing writes during the restore and Flyway does not run on an empty database. Scale with `kubectl -n rwx scale deploy/rwx --replicas=0` (Helm does not revert it until the next `helm upgrade`); the simplest check is that no pod answers: `kubectl -n rwx get pods -l app.kubernetes.io/instance=rwx` shows none.
- The app image must be the same version as the one that wrote the data, or newer (migrations only go forward; Flyway refuses a database that holds a migration the code does not know).
- Until the first real deploy the database may simply be dropped and recreated instead (`DROP DATABASE rwx` and `CREATE DATABASE rwx OWNER rwx` as `postgres`: `kubectl -n persistence exec postgres-1 -- psql -U postgres`). After it, never.

## 2. Compare row counts with the source

Run the same query on the source (or, after a real loss, compare with the counts recorded before) and on the restored database; the outputs must be identical. Counts are exact, include `flyway_schema_history` and the `spring_session` tables.

```sh
cat > counts.sql <<'SQL'
SELECT tablename, (xpath('/row/n/text()', query_to_xml(format('select count(*) as n from %I.%I', schemaname, tablename), false, true, '')))[1]::text AS rows
FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename;
SQL
kubectl -n persistence exec -i postgres-1 -- psql -U postgres -d rwx -tA -F ' ' -f - < counts.sql > counts-restored.txt
```

Expected: one line per table (`books`, `credentials`, `flyway_schema_history`, `licenses`, `movies`, `spring_session`, `spring_session_attributes`, `subscriptions`, `user_default_sources`, `user_settings`, `user_source_keys`, `users`, and later tables). `diff` against the counts of the source prints nothing. Anything written after the backup is expected to be missing; with the app stopped, a fresh backup taken right before a planned restore shows no difference. Delete `counts.sql` and `counts-*.txt` afterwards.

## 3. Start the app and check

Scale the app back (`--replicas=1`, or run `helm upgrade` again), then:

```sh
kubectl -n rwx rollout status deploy/rwx --timeout=180s
kubectl -n rwx logs deploy/rwx | grep -i flyway | cut -c1-300
curl -s -o /dev/null -w '%{http_code}\n' https://<host>/api/v1/me
curl -s -o /dev/null -w '%{http_code}\n' https://<host>/oauth2/authorization/idp
```

Expected: `deployment "rwx" successfully rolled out`; Flyway `Successfully validated <n> migration` and `Schema "public" is up to date. No migration necessary.`; `401` without a session; `302` to the IdP. A Flyway validation error means the image is older than the data (deploy the newer version).

Then in a browser on the public host, sign in through the IdP as an existing user: the lists, subscriptions and licenses of that user are there (open Settings and one list of each kind). A restored `spring_session` row may still be valid, so a browser that was signed in may stay signed in. Only this check proves the sign-in and the restored data together; it is part of the restore.

## 4. Rollback of a restore

The restore is the portal's, so is its rollback (keep the replaced database until the check passes: the portal's procedure decides how). If the check fails, stop the app again and restore the previous state the same way; do not run the app against a half-restored database.

## 5. Major version upgrade

A PostgreSQL major upgrade is the portal's operation on the cluster. After it, run section 2 against the counts taken before and section 3.
