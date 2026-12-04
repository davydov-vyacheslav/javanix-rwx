# Deploy RWX through the portal

RWX is installed with plain Helm (`helm upgrade --install`) from the OCI chart `deploy/chart`, on the portal's single-node k3s. There is no GitOps controller: the portal dropped Argo CD on 2026-12-02 (see the portal's `docs/runbooks/infrastructure.md`). This runbook says what is manual and how to check and roll back. Contract: `docs/infra-contract.md` (section numbers below refer to it); design: `docs/openspec/changes/portal-integration/design.md` section 6. Database: `docs/runbooks/db-restore.md`; metrics and logs: `docs/runbooks/observability.md`; local install and the E1 rehearsal: `docs/dev-notes.md`.

Limits, true everywhere: one node, one app replica, no HA; every deploy, node reboot and k3s upgrade is a short outage; the recovery point of the data is whatever the portal's CNPG backups give (none configured as of 2026-12-02, `db-restore.md`), with no point-in-time recovery promised by RWX. Nothing here is run by an agent; the commands are written for the owner. Never put a token, secret or key on a command line, in the repository or in this file.

## 1. Who does what

| Step | Who |
|---|---|
| Tag `vX.Y.Z` on `main` | owner (first tag `v0.1.0`) |
| Build and push the image `ghcr.io/davydov-vyacheslav/rwx:X.Y.Z` | CI on the tag |
| Package and push the OCI chart with `--version X.Y.Z --app-version X.Y.Z` | CI on the tag (task DV7, not written yet; until then section 3) |
| Make both GHCR packages public (once, after the first push) | owner |
| Install the version (section 4): `helm upgrade --install` with the production values | owner by hand for now; CI or ansible later (open) |
| Create the Deployment, Service, Ingress, ConfigMap, NetworkPolicy | Helm |
| TLS certificate for the host | cert-manager, when the portal has it (open) |
| Database, role, `pg-rwx` and `rwx-db` Secrets, namespace `rwx` and its label | the portal (sealed in production) |
| The client registration `rwx` and the sealed `rwx-oidc` | the portal's IdP side |
| Post-deploy checks, rollback decision | owner (sections 5 and 6) |

## 2. What must exist first (first deploy only)

The state on 2026-12-02: not done, each is a portal prerequisite of the change (tasks A2 to A5). Do not deploy before all hold.

1. The IdP is reachable on its public HTTPS issuer, has a stable signing key, ends its session on logout and tolerates a stale `id_token_hint` (A2), and hosts `apps.json` with CORS `*` if the switcher is wanted.
2. Client `rwx` is registered with the production redirect and post-logout URIs and a bcrypt secret (A3), and `rwx-oidc` (key `client-secret`, the plain value) is sealed in namespace `rwx`.
3. Database `rwx`, role `rwx`, the Secrets `pg-rwx` and `rwx-db`, and namespace `rwx` labelled `portal.dev/db-access=true` exist in production (A5; locally `up.sh` does it).
4. A production values file for the chart (`ingress.host`, `ingress.className`, `ingress.tls.*`, `auth.idp.issuer`, `datasourceContact`, `portal.appsUrl`), a kubeconfig for the VPS on the machine that installs, ansible for the node, DNS A record of the host, certificate issuer (A5). Where the production values file lives is not decided; it holds no secret.
5. `portal-lib` is published as `oci://ghcr.io/davydov-vyacheslav/charts` (A5); otherwise `helm dependency build` cannot fetch it (section 3).
6. A first version tag exists and the image package is public:

```sh
docker buildx imagetools inspect ghcr.io/davydov-vyacheslav/rwx:<X.Y.Z> | head -5
```

Expected: the manifest with `Platform: linux/amd64`. `denied` or `unauthorized` means the package is private or the tag was never pushed.

7. The HTTP to HTTPS redirect is configured on the platform (section 5 of the contract). Without it a plain-HTTP request builds an `http` `redirect_uri` that the IdP rejects.

## 3. Interim: packaging the chart by hand

Until CI publishes the chart (DV7), the owner packages it by hand from a checkout of the tag:

```sh
VERSION=<X.Y.Z>
git checkout "v$VERSION"
PKG=$(mktemp -d)
helm dependency build deploy/chart
helm package deploy/chart --version "$VERSION" --app-version "$VERSION" -d "$PKG"
helm registry login ghcr.io -u <github-user> --password-stdin   # paste a token with write:packages at the prompt, never in the shell line
helm push "$PKG/rwx-$VERSION.tgz" oci://ghcr.io/davydov-vyacheslav/charts
```

Expected: `Pushed: ghcr.io/davydov-vyacheslav/charts/rwx:<X.Y.Z>`. A packaged chart carries `portal-lib` inside it, so the installer does not need the library repository for this chart. Make the `charts/rwx` package public once. This section disappears when CI does it (DV7).

## 4. Deploy

Release first: from the portal repository `scripts/release.sh rwx <major|minor|patch>` computes the next version and pushes the tag `vX.Y.Z` (runbook `infrastructure/docs/runbooks/release.md`); CI then publishes the image `X.Y.Z`.

1. Install the version. Never `edge`, never a moving tag. The kube context must be the VPS (check `kubectl config current-context`); the values file is the production one (section 2, item 4):

```sh
helm upgrade --install rwx oci://ghcr.io/davydov-vyacheslav/charts/rwx --version X.Y.Z \
  --namespace rwx -f <production values file> --wait --timeout 5m
```

2. Watch it (`--wait` already blocks until the Deployment is ready):

```sh
helm list -n rwx
kubectl -n rwx rollout status deploy/rwx --timeout=180s
kubectl -n rwx get pods
```

Expected: the release `deployed`; `deployment "rwx" successfully rolled out`; one pod `1/1 Running`, restarts 0. The first start runs Flyway V001 against the empty database (a minute at most).

If it does not come up:

```sh
kubectl -n rwx describe pod -l app.kubernetes.io/instance=rwx | tail -30
kubectl -n rwx logs deploy/rwx --tail=50
```

Typical: `ImagePullBackOff` (package private or tag missing); `CrashLoopBackOff` with a message that the OIDC client "is not configured correctly" (the properties `portal.auth.idp.*`) or a blank-property message for `rwx.datasource.contact` (values missing); `password authentication failed` or a connection timeout (`rwx-db` differs from `pg-rwx`, or namespace `rwx` lacks `portal.dev/db-access=true`); the pod `Running` but not `Ready` (probe path or the management port, section 6 of the contract).

Memory: the image caps the heap at 128m (flags in `deploy/Dockerfile`, numbers in `docs/footprint.md`) and the pod limit is 448Mi. `OOMKilled` means the container limit was hit (raise `resources.limits.memory`); a `java.lang.OutOfMemoryError` exit (the JVM exits on it, the pod restarts) means the heap cap is too low: set `javaOpts` to the whole flag string of the Dockerfile with a larger `-Xmx`, then fix the Dockerfile. Both figures are from a run without signed-in traffic.

## 5. Post-deploy checks

1. Readiness and version. The actuator is on the management port 8081, not through the Ingress (contract section 6), so health is read by port-forward and the version from the Settings screen or the image tag:

```sh
kubectl -n rwx port-forward deploy/rwx 8081:8081 >/dev/null & sleep 2; curl -s localhost:8081/actuator/health/readiness; echo; curl -s localhost:8081/actuator/info; echo; kill %1
kubectl -n rwx get deploy rwx -o jsonpath='{.spec.template.spec.containers[0].image}{"\n"}'
```

Expected: `{"status":"UP"}`, `build.version` equal to X.Y.Z, and `ghcr.io/davydov-vyacheslav/rwx:<X.Y.Z>`.

2. HTTPS and the certificate:

```sh
kubectl -n rwx get certificate
curl -sI https://<host>/ | head -3
echo | openssl s_client -connect <host>:443 -servername <host> 2>/dev/null | openssl x509 -noout -issuer -subject -dates
```

Expected: certificate `READY True` (if cert-manager issues it), `HTTP/2 200`, a Let's Encrypt issuer that is not `(STAGING)`, the host as subject.

3. Forwarded headers and the sign-in redirect (contract section 5):

```sh
curl -s -o /dev/null -D - https://<host>/oauth2/authorization/idp | grep -iE '^(HTTP|location)' | grep -ioE '^HTTP[^ ]* [0-9]+|redirect_uri=[^&]*'
curl -sI https://<host>/manifest.webmanifest | grep -i '^cache-control'
curl -s -o /dev/null -w '%{http_code}\n' https://<host>/api/v1/me
curl -s -o /dev/null -w '%{http_code}\n' https://<host>/actuator/health
```

Expected: `HTTP/2 302` and a `redirect_uri` equal to `https://<host>/api/v1/auth/oidc/callback` (percent-encoded or not); `cache-control: no-cache`; `401` for `/api/v1/me`; `404` for `/actuator/info` and `/actuator/health` (the actuator is not on the public port). A `redirect_uri` starting with `http` means `X-Forwarded-Proto` is not reaching the app.

4. Sign in, in a browser on `https://<host>`: sign in through the IdP (GitHub behind it), you land in the app, Settings shows the version, add one book and one movie, reload (still signed in), sign out (you are sent to the IdP, then back to the RWX sign-in screen, and a new sign-in asks the IdP again), then sign in once more. Check the logs for errors, and that no token or key is in them:

```sh
kubectl -n rwx logs deploy/rwx --since=10m | jq -r 'select(.["log.level"]=="ERROR" or .["log.level"]=="WARN") | .message' | head
```

Expected: nothing or known warnings.

5. NetworkPolicy, the one RWX owns (8080 from the ingress controller namespace only). The HTTPS request of step 2 is already the allow case. The deny case, from a throwaway pod in an unrelated namespace (the app Service port is 80, the container port 8080):

```sh
kubectl create namespace np-probe
kubectl -n np-probe run np --rm -i --restart=Never --image=busybox:1.37 -- wget -qO- -T 3 http://rwx.rwx.svc.cluster.local/; echo "exit=$?"
kubectl delete namespace np-probe
```

Expected: a timeout and a non-zero exit. A response means the CNI does not enforce the policy.

## 6. Rollback and failed upgrades

Migrations are append-only from the first real deploy, so an older image cannot run against a schema a newer image migrated (Flyway refuses to start). The rules of the old runbook still hold:

- The new version never became ready and ran no migration (the pod died before Flyway, an image pull, a missing value): `helm rollback rwx -n rwx` (or install the previous version again as in section 4). Read `kubectl -n rwx logs deploy/rwx --previous` for `Migrating schema` lines first; if there are any, treat it as the next case.
- The new version ran a migration and is wrong: do not roll back the image. Roll forward (fix, tag `vX.Y.Z+1`, deploy it), or restore the data from before the upgrade (`db-restore.md`, with the downtime and the data lost since the backup) and deploy the old version.
- Before an upgrade that adds a migration, check what the portal's backup gives (`db-restore.md`: today nothing is configured) and take the backup the portal documents; without one, the upgrade is not reversible.
- Did the new version carry a migration: `git diff vOLD vNEW --stat -- backend/src/main/resources/db/migration`; empty means none.
- A change made by hand with `kubectl` is overwritten by the next `helm upgrade`; change the chart or the values instead.

Until the first real deploy V001 is edited in place and a development database may be dropped and recreated; after it, never.

## 7. Upgrades of the platform

Owned by the portal (k3s, cert-manager, CNPG, the IdP): RWX is affected as follows. A k3s upgrade or node reboot stops everything for minutes (accepted); the PVC of the database stays. After any platform change run section 5 steps 1 to 3 and the sign-in of step 4. An IdP restart or outage blocks sign-in only; signed-in users keep their RWX session.

## 8. Open points

- CI packaging and push of the OCI chart (DV7) and the portal's publication of `portal-lib`.
- Who installs in production: the owner by hand, a CI job on the tag, or ansible (owner question; CI would need a kubeconfig secret).
- Backups of the CNPG cluster: until they exist, the first deploy has no recovery point.
