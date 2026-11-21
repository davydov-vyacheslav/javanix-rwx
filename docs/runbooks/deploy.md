# Deploy to the VPS (k3s) and the rehearsal

Install and upgrade the chart `deploy/helm/rwx` on the single OVH VPS. Contract: `docs/infra-contract.md` (section numbers below refer to it); design: `docs/openspec/changes/ops-helm-chart/design.md` sections 12 and 15. Database restore: `docs/runbooks/db-restore.md`; external Postgres: `docs/runbooks/external-postgres.md`; metrics and logs: `docs/runbooks/observability.md`.

Limits, stated once and true everywhere: one node (OVH VPS-3, 12 GB, x86), one app replica, strategy `Recreate`, so every deploy, node reboot and k3s upgrade is a short outage (seconds for a deploy, minutes for k3s or a reboot); RPO up to 24 hours (one dump a day), no point-in-time recovery, no HA. The deploy is manual from the operator's workstation (owner decision 2026-11-21); there is no deploy job in CI.

Nothing here is run by an agent. Commands are written for the owner. `<ns>` is the namespace (`rwx`; `rwx-rehearsal` in the rehearsal), the release is `rwx`, so the Secrets are `rwx-app`, `rwx-db`, `rwx-backup-s3`, the Services `rwx` (8080) and `rwx-metrics` (8081), the pod of the database `rwx-postgresql-0`. Other release name: replace `rwx` in the names.

Shell: the secret-handling commands use bash (`read -s`, process substitution); run them in `bash`, not in a tool that records the terminal. Values are typed at a prompt, never put on a command line, never echoed, never written into the repository.

## 1. What the platform must provide (contract matched)

| Contract | Needs | Section here |
|---|---|---|
| 1, 4 (ingress controller, IngressClass) | k3s with its bundled Traefik (namespace `kube-system`, IngressClass `traefik`) | 2, 3 |
| 1, 4 (TLS) | cert-manager and `ClusterIssuer`s `letsencrypt-staging`, `letsencrypt-prod` | 4 |
| 1, 2 (storage) | default StorageClass `local-path` (k3s) for the embedded Postgres PVC | 3 |
| 1 (DNS) | A record of the host to the node | 5 |
| 1, 8 (namespace) | created by the operator; the chart never creates it | 6 |
| 3 (app Secret) | `rwx-app` with `github-client-id`, `github-client-secret` | 7, 8 |
| 2.1 (DB Secret) | `rwx-db` (production sets `db.existingSecret`); the chart also generates a kept admin Secret `rwx-postgresql-admin` | 9 |
| 2.4 (backups) | OVH bucket, a user limited to it (put, get, list, no delete), 30 day lifecycle, Secret `rwx-backup-s3` | 10, 11 |
| 7 (image) | `ghcr.io/davydov-vyacheslav/rwx:X.Y.Z`, public package (no pull secret) | 12 |
| 8 (NetworkPolicy) | a CNI that enforces them: k3s' bundled network policy controller | 17 |

What the chart creates itself, so you do not: the app, Services, Ingress (and through its annotation the TLS Secret `rwx-tls`, written by cert-manager), the StatefulSet with its PVC, the admin Secret `rwx-postgresql-admin` (random, kept on uninstall), the DB Secret `rwx-db` only when `db.existingSecret` is empty (not in production), NetworkPolicies, the backup CronJob `rwx-pgdump`. What it never creates outside CI values: the GitHub OAuth Secret and the bucket credential.

## 2. The VPS and k3s

Order the OVH VPS-3 (x86, a current Debian or Ubuntu LTS), add your SSH key, and update the system. Open only 22, 80 and 443 to the internet (OVH firewall or `ufw`); the Kubernetes API (6443) and the kubelet (10250) stay closed. With `ufw`, k3s also needs the pod and service ranges allowed (`ufw allow from 10.42.0.0/16 to any`, `ufw allow from 10.43.0.0/16 to any`, k3s documentation).

Install k3s (pin the version, do not follow whatever is newest on the day; take the current `stable` release from `https://docs.k3s.io` and record it in section 19):

```sh
curl -sfL https://get.k3s.io | INSTALL_K3S_VERSION='<vX.Y.Z+k3s1>' sh -s - server --write-kubeconfig-mode 600
sudo k3s kubectl get nodes
```

Expected: one node `Ready`. k3s ships Traefik (namespace `kube-system`, IngressClass `traefik`, the default class), ServiceLB (binds 80 and 443 on the node), `local-path` as the default StorageClass, CoreDNS, metrics-server and the embedded network policy controller (kube-router). Do not pass `--disable traefik`, `--disable local-storage` or `--disable-network-policy`.

Work from your workstation without opening 6443: copy the kubeconfig and tunnel the API over SSH.

```sh
ssh <vps> 'sudo cat /etc/rancher/k3s/k3s.yaml' > ~/.kube/rwx-vps.yaml && chmod 600 ~/.kube/rwx-vps.yaml
ssh -N -L 6443:127.0.0.1:6443 <vps> &
export KUBECONFIG=~/.kube/rwx-vps.yaml
kubectl get nodes
```

The file's `server:` is `https://127.0.0.1:6443`, which is the tunnel's end. The kubeconfig is an administrator credential: keep it outside git. Every `kubectl` and `helm` command below uses it.

## 3. Check the platform defaults

```sh
kubectl get ingressclass
kubectl get storageclass
kubectl -n kube-system get pods -l app.kubernetes.io/name=traefik
```

Expected: IngressClass `traefik` (the default class), StorageClass `local-path (default)` with provisioner `rancher.io/local-path`, the Traefik pod `Running`. The chart names the class and the storage class in `values-vps.yaml` (section 13) instead of relying on the defaults. `local-path` keeps data on the node disk, in `/var/lib/rancher/k3s/storage`: a lost disk is a restore from the last dump.

## 4. cert-manager and the ClusterIssuers

Install with Helm, CRDs included (take the current release from `https://cert-manager.io/docs/installation/helm/`; pin it, record it in section 19):

```sh
helm install cert-manager oci://quay.io/jetstack/charts/cert-manager --version <vX.Y.Z> \
  -n cert-manager --create-namespace --set crds.enabled=true
kubectl -n cert-manager rollout status deploy/cert-manager deploy/cert-manager-webhook deploy/cert-manager-cainjector --timeout=180s
```

Two ACME HTTP-01 issuers through Traefik (the contract convention, section 4; a wildcard is not needed). The e-mail is where Let's Encrypt sends expiry notices; it is not a secret.

```sh
kubectl apply -f - <<'YAML'
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata: {name: letsencrypt-staging}
spec:
  acme:
    server: https://acme-staging-v02.api.letsencrypt.org/directory
    email: <acme-email>
    privateKeySecretRef: {name: letsencrypt-staging-account}
    solvers: [{http01: {ingress: {ingressClassName: traefik}}}]
---
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata: {name: letsencrypt-prod}
spec:
  acme:
    server: https://acme-v02.api.letsencrypt.org/directory
    email: <acme-email>
    privateKeySecretRef: {name: letsencrypt-prod-account}
    solvers: [{http01: {ingress: {ingressClassName: traefik}}}]
YAML
kubectl get clusterissuer
```

Expected: both `READY True` within a minute (the ACME account is registered). The staging issuer issues certificates no browser trusts and has generous limits: always try a new host there first; production Let's Encrypt limits the number of certificates per host and week.

## 5. DNS

An `A` record of the public host (for example `rwx.<your-domain>`) to the VPS IPv4 address, at the DNS provider. No `AAAA` record unless you have checked that IPv6 reaches Traefik on the node (a broken `AAAA` makes the ACME challenge fail, because Let's Encrypt prefers IPv6). Check from the workstation:

```sh
dig +short A <host>
```

Expected: the node address. Ports 80 and 443 must reach the node from the internet (HTTP-01 needs 80).

## 6. Namespace

```sh
kubectl create namespace <ns>
```

Expected: `namespace/<ns> created`. No other label is required by the chart (contract section 8: the NetworkPolicies select the Traefik namespace by the standard label `kubernetes.io/metadata.name: kube-system`, which k3s' Traefik already has).

## 7. GitHub OAuth App

GitHub, Settings, Developer settings, OAuth Apps, New OAuth App:

- Application name: `RWX` (the rehearsal: `RWX rehearsal`).
- Homepage URL: `https://<host>`.
- Authorization callback URL: `https://<host>/api/v1/auth/github/callback` (contract section 3; exactly this path, `https`, the public host). An OAuth App has one callback URL, so the rehearsal gets its own App with the rehearsal host and the real one is created for the production host.
- Generate a client secret. GitHub shows it once; keep it in your password manager.

No other scope or permission is configured: the app uses the default user read access for sign-in.

## 8. Secret `rwx-app` (GitHub OAuth)

```sh
# in bash
read -rp 'GitHub client id: ' GH_ID
read -rsp 'GitHub client secret: ' GH_SECRET; echo
kubectl -n <ns> create secret generic rwx-app \
  --from-env-file=<(printf 'github-client-id=%s\ngithub-client-secret=%s\n' "$GH_ID" "$GH_SECRET")
unset GH_ID GH_SECRET
```

Expected: `secret/rwx-app created`, and no value on screen (`-s` hides the typing; `printf` is a shell builtin, so the values never appear in a process list; the env file is a pipe, not a file). The app fails fast at startup on empty GitHub credentials: a missing or empty key shows as a crash loop in section 14, not as a silent half-working sign-in.

Check the keys exist without printing a value:

```sh
kubectl -n <ns> get secret rwx-app -o json | jq '.data | keys'
```

Expected: `["github-client-id", "github-client-secret"]`. To rotate, create the Secret again (`kubectl delete secret` first, or `create ... --dry-run=client -o yaml | kubectl apply -f -`) and `kubectl -n <ns> rollout restart deploy/rwx`.

## 9. Secret `rwx-db` (embedded Postgres, production path)

The contract (2.1) has production set `db.existingSecret`, so the application password is yours and survives an uninstall. Create it before the first install: the embedded server reads it once, when it initialises an empty data directory, to create the role `rwx_app`. Changing the Secret later does not change the role's password; do both (`ALTER ROLE rwx_app PASSWORD ...` as `postgres` in the pod, then restart the app).

```sh
DBPW=$(openssl rand -base64 24 | tr -d '/+=')
kubectl -n <ns> create secret generic rwx-db \
  --from-env-file=<(printf 'jdbc-url=%s\nusername=%s\npassword=%s\n' 'jdbc:postgresql://rwx-postgresql:5432/rwx' rwx_app "$DBPW")
unset DBPW
```

Expected: `secret/rwx-db created`. The URL is the chart's Postgres Service `<release>-postgresql` and database `rwx`; the role name `rwx_app` is the one the restore runbook assumes. No `migration-*` keys: Flyway uses the same role (contract 2.1). The password is not shown anywhere and need not be written down: the Secret in the cluster is the copy, and a dump never contains it (roles are not in the dump). Leave `db.existingSecret` empty only in the rehearsal variant that tests the generated path (not needed: kind covers it).

The admin password (`rwx-postgresql-admin`, role `postgres`) is generated by the chart on the first install and kept on uninstall; nothing in the app uses it. The runbooks reach the admin role through the pod's local socket, which needs no password.

## 10. OVH Object Storage: bucket, user, policy, lifecycle

In the OVH control panel (Public Cloud project, Object Storage, S3-compatible API; the Swift API is not used):

1. Create a bucket in a region close to the VPS and different from where the VPS runs if it has several (a dump on the same site as the node does not survive a site loss). Name `<bucket>`, private (no public access), standard storage class. Record the region code (for example `gra`): the endpoint is `https://s3.<region>.io.cloud.ovh.net`, the S3 region value is `<region>`. Server-side encryption is the bucket's setting; enable it if offered (contract 2.4).
2. Create a user for the backups only (Users and Roles). Create its S3 credentials (access key id and secret; shown once) and put them in your password manager.
3. Attach a policy limiting that user to the bucket, with put, get and list and no delete (the job credential must not be able to erase backups, design section 6). The exact policy format is OVH's; the statement to enter is:

```json
{
  "Statement": [{
    "Sid": "RwxBackupWriteRead",
    "Effect": "Allow",
    "Action": ["s3:PutObject", "s3:GetObject", "s3:ListBucket", "s3:GetBucketLocation"],
    "Resource": ["arn:aws:s3:::<bucket>", "arn:aws:s3:::<bucket>/*"]
  }]
}
```

   Put (the upload), get and list (`rclone check` and the restore runbook) are what the job and the restore use; `GetBucketLocation` is requested by some clients. If a dump ever exceeds rclone's 200 MiB single-request limit, the upload goes multipart and also needs `s3:AbortMultipartUpload` and `s3:ListMultipartUploadParts` (neither deletes an object); add them then. Check the field names and the role the user needs (OVH may require a base role such as "ObjectStore operator" before a policy narrows it) against the current OVH documentation before relying on this block, and prove the result with the test in section 11.
4. Lifecycle rule: expire every object 30 days after creation (the bucket is dedicated to RWX backups, so no prefix filter; the rehearsal prefix is cleaned by the same rule). This needs the S3 API with an administrative credential of yours, not the backup user. With the AWS CLI (profile `ovh-admin` holds the administrative credential; the CLI is only the standard S3 client here):

```sh
cat > /tmp/lifecycle.json <<'JSON'
{"Rules": [{"ID": "expire-30d", "Status": "Enabled", "Filter": {"Prefix": ""}, "Expiration": {"Days": 30}}]}
JSON
aws --profile ovh-admin --endpoint-url https://s3.<region>.io.cloud.ovh.net s3api put-bucket-lifecycle-configuration \
  --bucket <bucket> --lifecycle-configuration file:///tmp/lifecycle.json
aws --profile ovh-admin --endpoint-url https://s3.<region>.io.cloud.ovh.net s3api get-bucket-lifecycle-configuration --bucket <bucket>
rm /tmp/lifecycle.json
```

Expected: the second command prints the rule `expire-30d` with `Days: 30`. If OVH rejects the call or the control panel offers no lifecycle for this storage class, the fallback is a prune: the chart has no prune step (the job credential is deliberately put-only, and the decision of the second credential is open, see section 20), so until it is decided prune by hand from the workstation with the administrative credential, at least monthly: `rclone delete S3:<bucket>/rwx/ --min-age 30d` (use `--dry-run` first). Record which of the two applies in the rehearsal table.

## 11. Secret `rwx-backup-s3` and the scope test

```sh
# in bash
read -rp 'S3 access key id: ' S3_ID
read -rsp 'S3 secret access key: ' S3_SECRET; echo
kubectl -n <ns> create secret generic rwx-backup-s3 \
  --from-env-file=<(printf 'access-key-id=%s\nsecret-access-key=%s\n' "$S3_ID" "$S3_SECRET")
unset S3_ID S3_SECRET
```

Expected: `secret/rwx-backup-s3 created`. Prove the credential can put, get and list and cannot delete or reach another bucket, with a throwaway pod (the same pod as `db-restore.md` section 2, which has the full manifest and uses the same Secret; apply it from there with this bucket's endpoint and region), then:

```sh
kubectl -n <ns> exec restore-rclone -- sh -c 'echo probe > /tmp/probe.txt && rclone copyto /tmp/probe.txt S3:<bucket>/rwx/delete-probe.txt'
kubectl -n <ns> exec restore-rclone -- rclone lsl S3:<bucket>/rwx/
kubectl -n <ns> exec restore-rclone -- rclone cat S3:<bucket>/rwx/delete-probe.txt
kubectl -n <ns> exec restore-rclone -- rclone deletefile S3:<bucket>/rwx/delete-probe.txt; echo "exit=$?"
kubectl -n <ns> exec restore-rclone -- rclone lsd S3: ; echo "exit=$?"
```

Expected: the upload and the listing show `delete-probe.txt`, `cat` prints `probe`, `deletefile` fails with `AccessDenied` or `403` and `exit=1` (or higher; the object stays), and listing buckets fails (`exit` not 0). A delete that succeeds means the policy is too wide: fix it before going on. The probe object is removed later with the administrative credential (or by the lifecycle rule). Delete the pod when done: `kubectl -n <ns> delete pod restore-rclone`.

## 12. The image

CI publishes `ghcr.io/davydov-vyacheslav/rwx` on every push to `main` (`edge`, `sha-<7>`) and on every release tag `vX.Y.Z` (`X.Y.Z`, `X.Y`); there is no `latest`. Production pins `X.Y.Z`, never `edge` (it moves with every merge). A package GitHub creates on the first push is private even in a public repository: before the first deploy, in GitHub, Packages, `rwx`, Package settings, set the visibility to public (the design assumes no pull secret). Without it the pod stays in `ImagePullBackOff` (section 14).

Check a tag exists (anonymous, public package):

```sh
docker buildx imagetools inspect ghcr.io/davydov-vyacheslav/rwx:<X.Y.Z> | head -5
```

Expected: the manifest with `Platform: linux/amd64`. A `denied` or `unauthorized` means the package is still private or the tag was never pushed (the owner pushes the first tag `v0.1.0`; CI runs on it).

## 13. `values-vps.yaml`

Kept outside git (it holds no secret, but it is the host's own configuration); only references and non-secret settings. The Secrets are named, never given. Replace the angle brackets.

```yaml
# image tag is given on the command line (section 15), not here
app:
  datasourceContact: "<email or URL sent to the data providers as the User-Agent contact>"
  existingSecret: rwx-app
db:
  existingSecret: rwx-db
postgresql:
  mode: embedded
  embedded:
    storageClass: local-path
    size: 5Gi
ingress:
  className: traefik
  host: <host>
  clusterIssuer: letsencrypt-prod          # letsencrypt-staging for a first try of a new host
backup:
  existingSecret: rwx-backup-s3
  s3:
    endpoint: https://s3.<region>.io.cloud.ovh.net
    region: <region>
    bucket: <bucket>
    prefix: rwx/                            # the rehearsal uses rehearsal/
```

Defaults that stay (not repeated): 1 replica, requests 512Mi and 250m, memory limit 768Mi, Postgres 256Mi to 512Mi, `networkPolicy.enabled`, controller namespace `kube-system`, monitoring namespace `monitoring`, schema `rwx`, schedule `17 3 * * *` (node time; the VPS runs UTC unless you changed it), image `ghcr.io/davydov-vyacheslav/rwx`. Adjust the resources after reading `kubectl top pod` on the live install. Do not put a secret value, `secrets.create`, or `ci` here: the chart refuses `secrets.create` without `ci`, and a values file in a repository is the leak the contract forbids.

Check the file against the chart before deploying (`helm lint` needs no cluster; the client-side dry run needs the tunnel of section 2, or use `kubeconform -strict` instead):

```sh
helm lint deploy/helm/rwx -f values-vps.yaml --set image.tag=<X.Y.Z>
helm template rwx deploy/helm/rwx -n <ns> -f values-vps.yaml --set image.tag=<X.Y.Z> | kubectl apply --dry-run=client -f -
```

Expected: `1 chart(s) linted, 0 chart(s) failed` (the "icon is recommended" notice is fine). A schema error names the missing value (host, bucket and endpoint, `datasourceContact`).

## 14. Deploy

From a checkout of the tag you deploy, so the chart and the image are the same version. The chart in the tree carries version `0.0.0`; package it with the release version so that `app.kubernetes.io/version` and the default image tag are right. Pin: the tag must be `X.Y.Z`.

```sh
VERSION=<X.Y.Z>
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "not a release tag"; false; }
git checkout "v$VERSION"
PKG=$(mktemp -d)
helm package deploy/helm/rwx --version "$VERSION" --app-version "$VERSION" -d "$PKG"
helm upgrade --install rwx "$PKG/rwx-$VERSION.tgz" -n <ns> -f values-vps.yaml \
  --set image.tag="$VERSION" --atomic --timeout 5m
```

Expected on a first install: Helm prints the release, `STATUS: deployed` and the chart notes (the Secrets the pod reads, the check commands, the public URL and the OAuth callback). `--atomic` rolls the release back when it does not become ready within five minutes (see section 16 for what that does and does not undo). The first start takes a minute or two: Postgres initialises, then the app runs Flyway V001.

If it does not come up:

```sh
kubectl -n <ns> get pods,pvc,certificate,ingress
kubectl -n <ns> describe pod -l app.kubernetes.io/component=app | tail -30
kubectl -n <ns> logs deploy/rwx --tail=50
```

Typical: `ImagePullBackOff` (package private or tag missing, section 12); `CrashLoopBackOff` with a message about empty GitHub credentials (section 8) or `RWX_DATASOURCE_CONTACT`; `schema "rwx" does not exist` (the database was initialised without the role or schema, for example a data directory left from an earlier install: section 18 wipes it); Postgres `Pending` (no StorageClass, section 3); `password authentication failed` (the `rwx-db` password differs from the one the data directory was initialised with, section 9).

## 15. Post-deploy checks

1. Rollout and pods.

```sh
kubectl -n <ns> rollout status deploy/rwx --timeout=180s
kubectl -n <ns> get pods
```

Expected: `deployment "rwx" successfully rolled out`; `rwx-<hash>` and `rwx-postgresql-0` `1/1 Running`, restarts 0.

2. Readiness and version on the management port (never behind the Ingress, so by port-forward; a port-forward does not pass the NetworkPolicy):

```sh
kubectl -n <ns> port-forward svc/rwx-metrics 8081:8081 &
curl -s localhost:8081/actuator/health/readiness; echo
curl -s localhost:8081/actuator/info | jq -r '.build.version'
kill %1
```

Expected: `{"status":"UP"}` and `<X.Y.Z>`. The same version is shown in the Settings screen.

3. HTTPS and the certificate.

```sh
kubectl -n <ns> get certificate
kubectl -n <ns> wait --for=condition=Ready certificate/rwx-tls --timeout=300s
curl -sI https://<host>/ | head -3
echo | openssl s_client -connect <host>:443 -servername <host> 2>/dev/null | openssl x509 -noout -issuer -subject -dates
```

Expected: certificate `rwx-tls` `READY True`; `HTTP/2 200`; issuer a Let's Encrypt intermediate (`R10`/`R11`/`E5`/`E6`, not `(STAGING)`; the staging issuer shows `(STAGING)` and `curl` needs `-k`), subject the host, dates covering 90 days. If the certificate stays `False`: `kubectl -n <ns> describe certificate,certificaterequest,order,challenge` (DNS not yet propagated, port 80 blocked, an `AAAA` record).

4. Forwarded headers and the sign-in redirect (contract section 4: the OAuth redirect and the `Secure` cookie depend on them):

```sh
curl -s -o /dev/null -D - https://<host>/oauth2/authorization/github | grep -iE '^(HTTP|location)' | grep -ioE '^HTTP[^ ]* [0-9]+|redirect_uri=[^&]*'
curl -sI https://<host>/manifest.webmanifest | grep -i '^cache-control'
curl -s -o /dev/null -w '%{http_code}\n' https://<host>/actuator/health
curl -s -o /dev/null -w '%{http_code}\n' https://<host>/api/v1/me
```

Expected: `HTTP/2 302` and a `redirect_uri` that is the `https` callback of the host (`https://<host>/api/v1/auth/github/callback`, percent-encoded or not); `cache-control: no-cache` for the manifest (the ingress must not override it); `404` for `/actuator/health` (the management port is not public); `401` for `/api/v1/me`. A `redirect_uri` starting with `http` (not `https`) means `X-Forwarded-Proto` is not reaching the app.

5. Sign in, in a browser on `https://<host>`: sign in with GitHub, the consent screen names your OAuth App, you land in the app, open Settings (version shown), add one book and one movie, reload (still signed in). Then check nothing is wrong in the logs:

```sh
kubectl -n <ns> logs deploy/rwx --since=10m | jq -r 'select(.["log.level"]=="ERROR" or .["log.level"]=="WARN") | .message' | head
```

Expected: nothing or known warnings; the logs are one JSON object per line, and contain no tokens or keys.

6. Backup, once (do not wait for 03:17):

```sh
kubectl -n <ns> create job --from=cronjob/rwx-pgdump pgdump-first
kubectl -n <ns> wait --for=condition=complete job/pgdump-first --timeout=180s
kubectl -n <ns> logs job/pgdump-first -c upload
```

Expected: `job.batch/pgdump-first condition met`; the upload container's log ends without an error (rclone prints a `0 differences found` style summary from the check). List it in the bucket as in `db-restore.md` section 2 (`rclone lsl S3:<bucket>/<prefix>`): one object `<yyyy>/<mm>/rwx-rwx-<utc>.dump`, size above zero. Then `kubectl -n <ns> delete job pgdump-first`. The CronJob runs daily; the check "newest object is less than 26 hours old" is yours, weekly, until the monitoring stack alerts on it (design section 6).

## 16. Rollback and failed upgrades

The strategy is `Recreate` and migrations are append-only from the first real deploy on, so an older image cannot run against a schema a newer image migrated: Flyway refuses to start when the database holds a migration the code does not know. Rules:

- The new version never became ready and `--atomic` rolled it back: nothing to do if no migration ran (the new pod died before Flyway or the release failed on the chart, a missing Secret, or the image pull). Read the log of the failed pod first: `kubectl -n <ns> logs deploy/rwx --previous`, and look for `Migrating schema` lines. If it says it migrated, treat it as the next case.
- The new version ran a migration and is wrong (crashes, or misbehaves): do not `helm rollback`; the old image will not start against the new schema. Roll forward: fix, tag `vX.Y.Z+1`, deploy it (section 14). Or restore the dump taken before the upgrade (below) and deploy the old version: `docs/runbooks/db-restore.md`, with the downtime and the data lost since the dump (up to 24 hours, or the minutes since the pre-upgrade dump).
- The new version ran no migration and misbehaves: `helm -n <ns> rollback rwx` (then `helm -n <ns> history rwx` to see it) is safe, or deploy the previous `X.Y.Z` with section 14. Check whether it ran one: `git diff vOLD vNEW --stat -- backend/src/main/resources/db/migration`; empty means none.
- Before any upgrade that adds a migration, take a dump by hand, so the restore point is minutes old, not a day:

```sh
kubectl -n <ns> create job --from=cronjob/rwx-pgdump pgdump-pre-upgrade
kubectl -n <ns> wait --for=condition=complete job/pgdump-pre-upgrade --timeout=180s
kubectl -n <ns> delete job pgdump-pre-upgrade
```

- Node or data lost: install the chart on the new node and restore as in `db-restore.md` section 7.

Until the first real deploy V001 is edited in place and a database may be wiped and recreated; after it, never (design section 15, contract section 9).

## 17. Manual NetworkPolicy check

CI proves the policies in kind (kindnet enforces them, `deploy/ci/chart-smoke.sh`), but not the k3s controller; k3s' bundled kube-router controller enforces them too, and this check confirms it on the real node. The policies are `rwx` (app pods: 8080 from the namespace labelled `kubernetes.io/metadata.name: kube-system`, 8081 from the one labelled `kubernetes.io/metadata.name: monitoring`, nothing else) and `rwx-postgresql` (5432 only from the app pods and the backup pods). Egress is not restricted. The checks use `busybox` (`wget`) and the Postgres image from the chart (`pg_isready`), throwaway pods, deleted at the end. Use `--max-time`: a denied connection times out, it is not refused.

```sh
kubectl -n <ns> get networkpolicy
```

Expected: `rwx` and `rwx-postgresql`.

Allowed traffic (each must succeed):

```sh
# 8080 from the ingress controller namespace: a request over HTTPS through Traefik (section 15 step 3) is already this proof.
# Directly, from a pod in kube-system (a throwaway pod there, deleted at once):
kubectl -n kube-system run np-allowed-http --rm -i --restart=Never --image=busybox:1.37 -- \
  wget -T 5 -qO /dev/null -S http://rwx.<ns>.svc:8080/ 2>&1 | head -1
# 5432 from a pod labelled as the app (the policy selects by label):
kubectl -n <ns> run np-allowed-db --rm -i --restart=Never --image=postgres:18.7 \
  --labels=app.kubernetes.io/name=rwx,app.kubernetes.io/instance=rwx,app.kubernetes.io/component=app -- \
  pg_isready -h rwx-postgresql -p 5432
# 8081 from the monitoring namespace (create it only if it does not exist; delete it after):
kubectl get namespace monitoring >/dev/null 2>&1 || { kubectl create namespace monitoring; MON_CREATED=1; }
kubectl -n monitoring run np-allowed-metrics --rm -i --restart=Never --image=busybox:1.37 -- \
  wget -T 5 -qO- http://rwx-metrics.<ns>.svc:8081/actuator/health/readiness
[ -n "$MON_CREATED" ] && kubectl delete namespace monitoring
```

Expected: `HTTP/1.1 200`, then `rwx-postgresql:5432 - accepting connections`, then `{"status":"UP"}`.

Denied traffic (each must fail by timeout, exit code 1 for `wget`, 2 for `pg_isready`):

```sh
# 8080 and 8081 from an unrelated namespace
kubectl -n default run np-denied-http --rm -i --restart=Never --image=busybox:1.37 -- \
  wget -T 5 -qO /dev/null http://rwx.<ns>.svc:8080/; echo "exit=$?"
kubectl -n default run np-denied-metrics --rm -i --restart=Never --image=busybox:1.37 -- \
  wget -T 5 -qO /dev/null http://rwx-metrics.<ns>.svc:8081/actuator/health/readiness; echo "exit=$?"
# 8081 from the ingress namespace (the controller may reach 8080 only)
kubectl -n kube-system run np-denied-mgmt --rm -i --restart=Never --image=busybox:1.37 -- \
  wget -T 5 -qO /dev/null http://rwx-metrics.<ns>.svc:8081/actuator/health/readiness; echo "exit=$?"
# 5432 from an unrelated namespace and from an unlabelled pod in the app namespace
kubectl -n default run np-denied-db --rm -i --restart=Never --image=postgres:18.7 -- \
  pg_isready -h rwx-postgresql.<ns>.svc -p 5432 -t 5; echo "exit=$?"
kubectl -n <ns> run np-denied-db2 --rm -i --restart=Never --image=postgres:18.7 -- \
  pg_isready -h rwx-postgresql -p 5432 -t 5; echo "exit=$?"
```

Expected: `wget: download timed out` and `exit=1`; `rwx-postgresql...:5432 - no response` and `exit=2`. A request that succeeds where it must be denied means the policy is not enforced (k3s started with `--disable-network-policy`, or another CNI): the deployment is not accepted until this is fixed, because the app trusts forwarded headers from anything that reaches 8080. Also confirm the app stayed healthy, which proves kubelet probes are not filtered: `kubectl -n <ns> get pods` shows `1/1`.

## 18. Upgrades

App: section 14 with the new `X.Y.Z` (and the pre-upgrade dump of section 16 when a migration is in it). A deploy takes the app down for the time of `Recreate` plus start-up (seconds to a minute); the Postgres pod is not restarted by an app change.

Chart values (resources, the schedule): edit `values-vps.yaml` and run section 14 again with the same version; the Postgres pod restarts only if its own config changes (a few seconds of database downtime).

PostgreSQL: the minor (`postgresql.embedded.image.tag`, `18.x`) is a pod restart. A major (18 to 19) is a dump and restore into a fresh volume: `db-restore.md` section 8.

cert-manager: `helm upgrade cert-manager oci://quay.io/jetstack/charts/cert-manager --version <vX.Y.Z> -n cert-manager --set crds.enabled=true` (read its release notes; issued certificates and issuers stay).

k3s (one node, so everything stops): take a dump (section 16), then run the install command of section 2 with the next `INSTALL_K3S_VERSION` (one minor version at a time, never skipping one; read the k3s release notes). The service restarts: the API, Traefik and all pods are away for a few minutes (accepted); the PVC data on `local-path` stays; the bundled Traefik is re-applied by k3s. After it: `kubectl get nodes`, then section 15 steps 1 to 3. A node reboot (kernel updates) is the same outage; the pods start again by themselves, Postgres replays its WAL from the PVC.

Wipe a deployment (throwaway only, never after the first real deploy):

```sh
helm -n <ns> uninstall rwx
kubectl delete namespace <ns>
kubectl get pv
```

`helm uninstall` keeps the PVC and the Secrets `rwx-db` (chart-generated) and `rwx-postgresql-admin` on purpose; deleting the namespace removes them and the PVC, and `local-path` deletes the volume's data with its PV (expected: `kubectl get pv` shows no volume of the namespace within a minute; on the node `sudo ls /var/lib/rancher/k3s/storage` has no directory for it). Anything left is a data directory that the next install would reuse, with the old role password.

## 19. Rehearsal (throwaway install, exit criterion 3 of the change)

Purpose: prove what kind cannot: the real ingress, a real certificate, the real GitHub OAuth round trip, the NetworkPolicy enforcement, the OVH bucket, and the restore, on the VPS. V001 is still editable, so this is not the first deploy: the database is thrown away. The real first deploy stays after the Security phase. The owner runs it; fill the result column as you go and keep the table (in this file, below, or in the pull request). A failed step is recorded as a failure, with what was done about it.

Limits that hold in the rehearsal too: single node, RPO 24 h, no point-in-time recovery. Use a separate host (`rwx-rehearsal.<your-domain>`), a separate GitHub OAuth App, the namespace `rwx-rehearsal` and the bucket prefix `rehearsal/` so nothing of it can be mistaken for production. Image: the release tag if `v0.1.0` exists, otherwise a `sha-<7>` tag of `main` (rehearsal only: it proves nothing about the release tag and section 14's pin check is skipped; production never does this).

Owner prepares (before the day): the VPS and k3s (section 2), a DNS A record for the rehearsal host (section 5), cert-manager and the issuers (section 4), the bucket, user, policy and lifecycle (section 10), a public GHCR package (section 12), the rehearsal GitHub OAuth App with callback `https://<rehearsal-host>/api/v1/auth/github/callback` (section 7). Have `kubectl`, `helm`, `jq`, `openssl`, `dig`, `docker` and `aws` (or the OVH console) on the workstation, and the tunnel of section 2 open.

Result table (copy it into your notes, one row per step, `OK` / `FAIL` / `n/a` and what you saw):

| # | Step | Expected | Result | Date, notes |
|---|---|---|---|---|
| 1 | Section 2: k3s installed, version recorded; `kubectl get nodes` | one node `Ready` | | k3s version: |
| 2 | Section 3: IngressClass `traefik`, StorageClass `local-path (default)`, Traefik `Running` | as listed | | |
| 3 | Section 4: cert-manager installed; both ClusterIssuers `READY True` | as listed | | cert-manager version: |
| 4 | Section 5: `dig +short A <rehearsal-host>` | the node address | | |
| 5 | Section 6: namespace `rwx-rehearsal` created | created | | |
| 6 | Section 8: `rwx-app` created from the rehearsal OAuth App, keys listed | two keys, no value shown | | |
| 7 | Section 9: `rwx-db` created | created | | |
| 8 | Section 10 and 11: `rwx-backup-s3` created; put, get and list work; delete is denied; other buckets are not listable | as listed | | policy format accepted by OVH: |
| 9 | Lifecycle: `get-bucket-lifecycle-configuration` shows 30 days; or the prune fallback chosen | rule shown | | lifecycle supported by OVH: yes / no (fallback) |
| 10 | Section 13: `values-vps.yaml` for the rehearsal (host, prefix `rehearsal/`, issuer `letsencrypt-staging`); `helm lint` and `helm template ... \| kubectl apply --dry-run=client` | no error | | |
| 11 | Section 14: deploy, issuer staging; `rollout status` | rolled out, 2 pods `1/1` | | image tag: |
| 12 | Section 15 step 2: readiness and `build.version` on 8081 by port-forward | `UP`, the deployed version | | |
| 13 | Staging certificate: `kubectl -n rwx-rehearsal get certificate` and the `openssl` issuer line | `READY True`, issuer `(STAGING)` | | time to issue: |
| 14 | Switch to the production issuer: set `ingress.clusterIssuer: letsencrypt-prod`, `kubectl -n rwx-rehearsal delete certificate rwx-tls` and `kubectl -n rwx-rehearsal delete secret rwx-tls`, deploy again (section 14, same version) | certificate re-issued | | |
| 15 | Section 15 step 3: HTTPS, real Let's Encrypt chain, no `-k` | `HTTP/2 200`, issuer `R10`/`R11`/`E5`/`E6`, 90 days | | issuer seen: |
| 16 | `curl -sI http://<rehearsal-host>/` (plain HTTP, record only) | note whether it redirects to HTTPS | | redirect: yes / no (the chart and the contract specify none, section 20) |
| 17 | Section 15 step 4: `redirect_uri` is the `https` callback, manifest `no-cache`, `/actuator/health` 404, `/api/v1/me` 401 | as listed | | |
| 18 | Section 15 step 5: browser sign-in with GitHub (rehearsal OAuth App), add a book and a movie, reload | signed in, data kept | | GitHub account: |
| 19 | Sign out and in again; sign in from a second browser or private window | works | | |
| 20 | Section 17: NetworkPolicy allowed traffic (3 checks) | all succeed | | |
| 21 | Section 17: NetworkPolicy denied traffic (5 checks), app `1/1` afterwards | all fail by timeout | | |
| 22 | Section 15 step 6: backup Job `pgdump-first` completes; object in `rehearsal/<yyyy>/<mm>/` in the OVH bucket | job complete, size above zero | | object name, size: |
| 23 | Insert recognisable data in the browser (3 books, 2 movies) before the next step, then run the backup Job again | second object | | row counts expected for step 25: |
| 24 | `db-restore.md` sections 2 to 5 with the second dump: list, download, clean database `rwx_restore`, `pg_restore`, ownership check, row counts identical to the source | `IDENTICAL`, 0 objects not owned by `rwx_app`, 0 in `public` | | |
| 25 | `db-restore.md` section 6: scale to 0, rename the databases, scale to 1, Flyway lines, readiness | ready, `Schema "rwx" is up to date` | | |
| 26 | `db-restore.md` section 6, browser sign-in: sign in with GitHub as the same user; the books and movies of step 23 are there; Settings opens | the data is there | | the entry that `db-restore.md` is waiting for |
| 27 | `db-restore.md` section 7: the rollback of the swap works (optional, rename back and forth once) | app ready both ways | | |
| 28 | `kubectl -n rwx-rehearsal top pod` after the steps above | numbers recorded | | memory app / postgres: ; adjust requests in `values-vps.yaml` |
| 29 | Node reboot (`sudo reboot` on the VPS; the accepted outage): pods come back by themselves, `https://<rehearsal-host>` works, data is there | all `1/1` within a few minutes | | outage minutes: |
| 30 | Wipe: section 18 (`helm uninstall`, delete the namespace, check `kubectl get pv` and the node's storage directory) | no PV, no data directory left | | |
| 31 | Clean up outside the cluster: objects under `rehearsal/` in the bucket (administrative credential; the probe object too), the DNS record, the rehearsal OAuth App, `values-vps.yaml` of the rehearsal, `restore.dump` and `counts-*.txt` on the workstation | removed | | |

When all rows are `OK` (or the failures are fixed and re-run), exit criterion 3 of `ops-helm-chart` is met: HTTPS with a real certificate (15), the OAuth round trip (18, 26), a backup in the OVH bucket (22), a restore (24 to 26). Then append the entry for the real VPS to `docs/runbooks/db-restore.md` (the section "Verified restore record": date, environment, outcome, the dump size and the browser sign-in result of row 26) and record the versions of k3s and cert-manager, the OVH policy format and lifecycle outcome here:

| Recorded versions | |
|---|---|
| k3s | |
| cert-manager | |
| Traefik chart bundled by that k3s | |
| OVH: policy format, lifecycle supported | |
| Rehearsal date and outcome | |

## 20. Open points

- The chart has no prune step, so a bucket without lifecycle support has only the manual prune of section 10 (the design leaves the second credential open).
- No HTTP to HTTPS redirect is configured by the chart (the contract has none) or by this runbook; Traefik's global redirect is node-level configuration (k3s `HelmChartConfig`), and its chart values depend on the Traefik chart that the k3s version bundles. Row 16 of the rehearsal records what the node does; decide after it.
