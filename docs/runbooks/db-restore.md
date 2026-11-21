# Database restore (embedded PostgreSQL)

Restore the RWX database from a daily dump in the S3-compatible bucket. Contract: `docs/infra-contract.md` section 2.4. Target version: PostgreSQL 18, the same major as the dump (a dump is also the way to a new major, see section 8).

Limits, stated once and true everywhere: one node, one app replica, RPO up to 24 hours (one dump a day, so up to a day of changes is lost), no point-in-time recovery (no WAL archiving), no HA. A restore is manual and takes the app down for its duration. The dump is a plain copy of user data: it contains the data source (TMDb) API keys in clear text and, until the Security phase (phase 8) encrypts them, the license keys in clear text. Whoever holds a dump or the bucket credential can read them; the bucket stays private, and a downloaded dump is deleted when the restore is done.

External mode (`postgresql.mode: external`) has no dump from this chart; the owner of that server restores it. The role and schema rules in section 3 are the same.

In the commands, `<ns>` is the namespace (default `rwx`) and the release is `rwx`, so the pod is `rwx-postgresql-0` and the Secrets are `rwx-db` and `rwx-backup-s3`; adjust the names if the release has another name.

## 1. What a dump is

`pg_dump --format=custom --no-owner --no-acl --schema=<db.schema>` of database `rwx`: only the schema (default `rwx`), no ownership, no grants, no roles, no `public`. Object `<prefix><yyyy>/<mm>/rwx-<schema>-<yyyymmddThhmmssZ>.dump`, time in UTC. Consequences for the restore:

- Roles and database are not in the dump; they come from the provisioning SQL (section 3), as on a new install.
- `pg_restore --schema=rwx` does not restore the `CREATE SCHEMA` entry: the schema must exist first and be owned by `rwx_app`.
- Because of `--no-owner`, every restored object belongs to the role that runs `pg_restore`; `--role=rwx_app` makes that the application role, as it is on a normal install.

## 2. List and download a dump

The bucket credential (Secret `rwx-backup-s3`, keys `access-key-id` and `secret-access-key`) needs put, get and list on the bucket and no delete: list and get are exactly what a restore uses, so the backup credential is enough. Use any machine that reaches the endpoint with `rclone`. In-cluster, a throwaway pod with the same image and Secret as the backup job needs no local install (set `RCLONE_CONFIG_S3_ENDPOINT` to the value of `backup.s3.endpoint` and `RCLONE_CONFIG_S3_REGION` to `backup.s3.region`):

```sh
kubectl -n <ns> apply -f - <<'YAML'
apiVersion: v1
kind: Pod
metadata: {name: restore-rclone}
spec:
  restartPolicy: Never
  securityContext: {runAsNonRoot: true, runAsUser: 999, runAsGroup: 999, seccompProfile: {type: RuntimeDefault}}
  containers:
    - name: rclone
      image: rclone/rclone:1.75              # the tag of backup.rclone.image
      command: [sleep, "3600"]
      securityContext: {allowPrivilegeEscalation: false, readOnlyRootFilesystem: true, capabilities: {drop: ["ALL"]}}
      env:
        - {name: HOME, value: /tmp}
        - {name: RCLONE_CONFIG_S3_TYPE, value: s3}
        - {name: RCLONE_CONFIG_S3_PROVIDER, value: Other}
        - {name: RCLONE_CONFIG_S3_ENDPOINT, value: "https://s3.<region>.io.cloud.ovh.net"}
        - {name: RCLONE_CONFIG_S3_REGION, value: "<region>"}
        - {name: RCLONE_CONFIG_S3_NO_CHECK_BUCKET, value: "true"}
        - {name: RCLONE_CONFIG_S3_ACCESS_KEY_ID, valueFrom: {secretKeyRef: {name: rwx-backup-s3, key: access-key-id}}}
        - {name: RCLONE_CONFIG_S3_SECRET_ACCESS_KEY, valueFrom: {secretKeyRef: {name: rwx-backup-s3, key: secret-access-key}}}
      volumeMounts: [{name: tmp, mountPath: /tmp}]
  volumes: [{name: tmp, emptyDir: {}}]
YAML
kubectl -n <ns> wait --for=condition=Ready pod/restore-rclone --timeout=60s
kubectl -n <ns> exec restore-rclone -- rclone lsl S3:<bucket>/<prefix>
```

`lsl` lists recursively. Expected: one line per day, size, UTC time, the path below the prefix, for example

```
    48291 2026-11-21 08:25:35.125256002 2026/11/rwx-rwx-20261121T082536Z.dump
```

Pick the object (the newest unless there is a reason not to; the name sorts by time), stream it to the workstation and check it is a custom archive that `pg_restore` can read:

```sh
key=2026/11/rwx-rwx-20261121T082536Z.dump
kubectl -n <ns> exec restore-rclone -- rclone cat "S3:<bucket>/<prefix>$key" > restore.dump
head -c 5 restore.dump; echo                                    # PGDMP
kubectl -n <ns> exec -i rwx-postgresql-0 -- pg_restore --list < restore.dump | head -3
```

The dump was size-checked against the bucket by the backup job (`rclone check`). The bucket does not give a content hash for every provider, so a successful `--list` and the row counts of section 5 are the integrity check. A zero-byte or truncated file fails `--list`.

## 3. Create a clean database

Run as the administrative role `postgres`, which the Postgres image trusts on its local socket inside the pod (no password is typed). The database is owned by `postgres`, never by `rwx_app` (contract 2.2); the role `rwx_app` already exists on the install. On a fresh server where it does not, run the provisioning SQL of `docs/runbooks/external-postgres.md` section 2 instead of this block (it creates the role and the database `rwx`; then skip to the `pg_restore` step, because that SQL already creates the empty schema).

```sh
kubectl -n <ns> exec -i rwx-postgresql-0 -- psql -U postgres -d postgres -v ON_ERROR_STOP=1 <<'SQL'
CREATE DATABASE rwx_restore;
REVOKE ALL ON DATABASE rwx_restore FROM PUBLIC;
GRANT CONNECT ON DATABASE rwx_restore TO rwx_app;
ALTER ROLE rwx_app IN DATABASE rwx_restore SET search_path = rwx;
\c rwx_restore
REVOKE ALL ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA rwx AUTHORIZATION rwx_app;
SQL
```

Expected: `CREATE DATABASE`, `REVOKE`, `GRANT`, `ALTER ROLE`, `You are now connected to database "rwx_restore" ...`, `REVOKE`, `CREATE SCHEMA`. Use the value of `db.schema` instead of `rwx` if it differs. A separate database next to the live one means the live data is untouched until section 6.

## 4. Restore

```sh
kubectl -n <ns> exec -i rwx-postgresql-0 -- pg_restore -U postgres -d rwx_restore \
  --no-owner --no-acl --schema=rwx --role=rwx_app --exit-on-error --single-transaction < restore.dump
```

Expected: no output and exit code 0. Options: `--schema=rwx` restores exactly what was dumped and nothing else; `--no-owner --no-acl` match the dump (nothing to apply, and a stray `ALTER OWNER` from an older dump could not fail the run); `--role=rwx_app` makes every object belong to the application role; `--exit-on-error --single-transaction` make it all or nothing: on any error the database stays empty and the fix is to drop it (`DROP DATABASE rwx_restore;`) and start again at section 3. `pg_restore` reads the dump from standard input, so the file never has to be copied into the pod. No extension is created: V001 needs none.

Check ownership and that nothing landed in `public` (expected `0|43` for the number of objects not owned by `rwx_app` and the total, the second figure changes with migrations, and `0`):

```sh
kubectl -n <ns> exec -i rwx-postgresql-0 -- psql -U postgres -d rwx_restore -tA \
  -c "select count(*) filter (where pg_get_userbyid(relowner) <> 'rwx_app'), count(*) from pg_class where relnamespace = 'rwx'::regnamespace" \
  -c "select count(*) from pg_class where relnamespace = 'public'::regnamespace"
```

## 5. Compare row counts with the source

Same query on the live (or any source) database and on the restored one; the outputs must be identical. The counts are exact (`count(*)` per table), not estimates, and include `flyway_schema_history` and the `spring_session` tables.

```sh
cat > counts.sql <<'SQL'
SELECT tablename, (xpath('/row/n/text()', query_to_xml(format('select count(*) as n from %I.%I', schemaname, tablename), false, true, '')))[1]::text AS rows
FROM pg_tables WHERE schemaname = 'rwx' ORDER BY tablename;
SQL
for d in rwx rwx_restore; do
  kubectl -n <ns> exec -i rwx-postgresql-0 -- psql -U postgres -d $d -tA -F ' ' -f - < counts.sql > counts-$d.txt
done
diff counts-rwx.txt counts-rwx_restore.txt && echo IDENTICAL
```

Expected: the table list (`books`, `credentials`, `flyway_schema_history`, `licenses`, `movies`, `spring_session`, `spring_session_attributes`, `subscriptions`, `user_default_sources`, `user_settings`, `user_source_keys`, `users`, and later tables) with equal numbers, then `IDENTICAL`. After a real disaster the source is gone, so the comparison is with what the dump should hold: the counts at the dump time (the application's last known numbers, or the backup job's day), or the previous dump restored the same way. A restore into a database that differs from the live one only by what changed since the dump is expected to differ by exactly that; if the source is live, compare right after a fresh `kubectl create job --from=cronjob/rwx-pgdump`, and with the app scaled to 0 so nothing is written in between.

## 6. Start the app against the restored database

The app reads the database name from the `jdbc-url` of the Secret (`rwx-db`, ends in `/rwx`). The least error-prone swap is to rename the databases, which needs no Secret edit and is reversible; the role-level `search_path` setting follows the database, not its name.

```sh
kubectl -n <ns> scale deploy/rwx --replicas=0
kubectl -n <ns> wait --for=delete pod -l app.kubernetes.io/component=app --timeout=90s
kubectl -n <ns> exec -i rwx-postgresql-0 -- psql -U postgres -d postgres -v ON_ERROR_STOP=1 \
  -c "ALTER DATABASE rwx RENAME TO rwx_old" -c "ALTER DATABASE rwx_restore RENAME TO rwx"
kubectl -n <ns> scale deploy/rwx --replicas=1
kubectl -n <ns> rollout status deploy/rwx --timeout=180s
kubectl -n <ns> logs deploy/rwx | grep -i "flyway" | cut -c1-400
```

Expected: `ALTER DATABASE` twice, `deployment "rwx" successfully rolled out`, and Flyway lines `Successfully validated 1 migration` (more after later migrations) and `Schema "rwx" is up to date. No migration necessary.` A mismatch (a dump from a newer app version than the running image, or a missing history table) fails Flyway validation and the pod does not become ready: the app image must be the same version as, or newer than, the one that took the dump (migrations only go forward). If the rename is refused with `is being accessed by other users`, something still holds a connection (the backup job or a leftover pod): list them with `select pid, usename, datname from pg_stat_activity where datname in ('rwx','rwx_restore')` and stop the holder.

Sign-in check, from a workstation:

```sh
kubectl -n <ns> port-forward svc/rwx 8080:8080 &
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/v1/me                       # 401 without a session
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/oauth2/authorization/github     # 302 to github.com
```

Then, in a browser on the public host, sign in with GitHub as an existing user: the lists, subscriptions and licenses of that user must be there (open the Settings screen and one list of each kind). Sessions are in the dump; a restored `spring_session` row may still be valid, so a browser that was signed in before may stay signed in. Only the browser check proves the OAuth callback and the restored data together, so it is part of the restore, not optional on the VPS. Delete the stand-in pods and the downloaded file when the check passes:

```sh
kubectl -n <ns> delete pod restore-rclone
rm -f restore.dump counts.sql counts-*.txt
```

Keep `rwx_old` for a few days as the rollback, then `DROP DATABASE rwx_old;`.

## 7. Rollback of the restore

Before `rwx_old` is dropped, undo the swap:

```sh
kubectl -n <ns> scale deploy/rwx --replicas=0
kubectl -n <ns> wait --for=delete pod -l app.kubernetes.io/component=app --timeout=90s
kubectl -n <ns> exec -i rwx-postgresql-0 -- psql -U postgres -d postgres -v ON_ERROR_STOP=1 \
  -c "ALTER DATABASE rwx RENAME TO rwx_restore" -c "ALTER DATABASE rwx_old RENAME TO rwx"
kubectl -n <ns> scale deploy/rwx --replicas=1
```

If the restore itself failed (sections 3 and 4), the live database was never touched: drop `rwx_restore` and try the previous dump.

When the whole node or its volume is lost: install the chart on the new node and scale the app to 0 right away, before it runs Flyway (a fresh install provisions the empty database `rwx`, the role and the empty schema `rwx` from the init script; `db.existingSecret` keeps the old password, otherwise a new one is generated). Then restore into that empty schema instead of a second database: skip section 3 and run section 4 with `-d rwx`, then section 5 against the expected counts and section 6 without the rename. If the app already started, the schema holds tables: `DROP SCHEMA rwx CASCADE; CREATE SCHEMA rwx AUTHORIZATION rwx_app;` first.

## 8. Major version upgrade

The same procedure with a new Postgres image: install the chart with the new `postgresql.embedded.image.tag` on a fresh volume, restore the latest dump as in this runbook (a fresh volume gets its init script), compare, start. A dump from 18 restores into 19; the reverse is not supported by PostgreSQL.

## Verified restore record

Exit criterion 2 of the change `ops-helm-chart`. Entries are appended, newest last; a failure is recorded as well as a success.

### 2026-11-21, kind (rehearsal on a workstation, not the VPS)

Environment: kind v1.34.0 cluster `rwx-restore` (throwaway, deleted afterwards), chart `deploy/helm/rwx` embedded mode with `ci/values-kind.yaml` and the real application image built from `deploy/docker/Dockerfile` (version `0.0.0-10-gfbed0d8`), PostgreSQL 18 (chart default image), bucket stand-in `rclone serve s3` in the namespace (no real object storage, so the OVH endpoint, lifecycle and credential scope are not proven by this entry).

Procedure: the app started on the empty database and ran Flyway V001; recognisable rows were inserted with SQL as `rwx_app` (2 users, 2 credentials, 2 user settings, 7 books, 5 movies, 3 subscriptions, 1 license, 2 default sources, 1 source key, 1 session; the keys and names are dummies, marked `restore-check`); the CronJob was run once with `kubectl create job --from=cronjob/rwx-pgdump`; the dump was listed and downloaded as in section 2 (object `2026/11/rwx-rwx-20261121T082536Z.dump`, 48291 bytes, begins `PGDMP`); a clean database was created and the dump restored as in sections 3 and 4; the databases were swapped as in section 6.

Outcome:

- First attempt failed. It assumed `pg_restore --schema=rwx` would create the schema (with `GRANT CREATE ON DATABASE` to `rwx_app` so that `--role=rwx_app` could): `pg_restore: error: could not execute query: ERROR: schema "rwx" does not exist`. The archive lists the `SCHEMA rwx` entry, but `--schema=rwx` does not select it. Fix: create the schema owned by `rwx_app` beforehand (now section 3), no `CREATE` privilege on the database is granted. The failed attempt left an empty database that was dropped.
- Second attempt: `pg_restore` exit 0. Ownership: 0 of 43 objects in schema `rwx` not owned by `rwx_app`; 0 relations in `public`; the database is owned by `postgres`.
- Row counts per table, source and restored, identical for all 12 tables (`books` 7, `credentials` 2, `flyway_schema_history` 1, `licenses` 1, `movies` 5, `spring_session` 1, `spring_session_attributes` 0, `subscriptions` 3, `user_default_sources` 2, `user_settings` 2, `user_source_keys` 1, `users` 2); `diff` printed nothing.
- App start: after the rename the pod became ready (application started in 7.7 s); Flyway validated 1 migration and reported `Schema "rwx" is up to date`; readiness `{"status":"UP"}`; `GET /api/v1/me` 401; 5 connections as `rwx_app` to database `rwx`.
- Not covered: the sign-in with GitHub (the kind install has dummy OAuth credentials and the app has no other login, by design); only the 401 and the redirect to GitHub were checked. The browser sign-in of section 6 is done in the VPS rehearsal (task O13) and recorded here then. Also not covered: a dump from a larger database, timing at size, the real bucket.
