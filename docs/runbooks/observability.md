# Observability

What the app emits and what can be looked at today. Contract: `docs/infra-contract.md` section 6. The portal has no monitoring stack yet (portal `TODO.md`, Observability: stack, logs, traces, alerts and a shared `ServiceMonitor` in `portal-lib` are open), and the RWX chart ships no Prometheus object, dashboard or monitoring NetworkPolicy. Until a stack exists, `kubectl logs`, `kubectl top`, `kubectl get events` and the probes are the observability.

Limits, true everywhere: one node, one app replica, no HA, no point-in-time recovery.

## 1. What the app emits

| Signal | Where | Notes |
|---|---|---|
| Metrics | `/actuator/prometheus` | Prometheus text. JVM, process, HTTP server (`http_server_requests_seconds_*`), Hikari (`hikaricp_*`); every series carries `application="rwx"` and `version="<app version>"`. No histogram buckets (latency is a mean and a max), no business metrics. |
| Health | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | Probes. |
| Build info | `/actuator/info` | `build.version`, `build.time`, commit. |
| Logs | stdout, one JSON object per line (Elastic Common Schema) | Set in the ConfigMap. No secrets, license keys, provider keys, tokens or user query text above DEBUG. |
| Traces | none | OTLP is deferred; nothing consumes traces. |

The whole actuator is on the management port 8081 (chart: `extraPorts` plus `MANAGEMENT_SERVER_PORT`), never behind the Ingress and with no Service port. The public port 8080 answers 404 for `/actuator/*`. The probes use 8081. A scraper needs the portal's stack and `networkPolicy.monitoringNamespaceLabels` (contract section 6).

## 2. What to look at today

```sh
kubectl -n rwx get pods
kubectl -n rwx top pod
kubectl -n rwx get events --sort-by=.lastTimestamp | tail
kubectl -n rwx logs deploy/rwx --since=1h | jq -r 'select(.["log.level"]=="ERROR" or .["log.level"]=="WARN") | [.["@timestamp"], .message] | @tsv' | head -20
kubectl -n rwx port-forward deploy/rwx 8081:8081 >/dev/null & sleep 2; curl -s localhost:8081/actuator/health; echo; kill %1
```

Expected: one pod `1/1 Running` with few restarts, memory below the 448Mi limit (about 330 to 350 MiB RSS expected, see `docs/footprint.md`), no `OOMKilled` in `kubectl -n rwx describe pod`, ECS lines parsing as JSON, and `{"status":"UP"}`. The version is on the Settings screen. Health is `DOWN` when the database is unreachable (check `postgres-1` in namespace `persistence` and the label `portal.dev/db-access=true` on `rwx`); an IdP outage does not make the app unhealthy.

## 3. Metrics and info by hand

The quick look is a port-forward to the pod (the Service has no 8081; a port-forward does not pass the NetworkPolicy):

```sh
kubectl -n rwx port-forward deploy/rwx 8081:8081 &
curl -s localhost:8081/actuator/info
curl -s localhost:8081/actuator/prometheus | grep -m3 '^jvm_memory_used_bytes'
kill %1
```

Expected: JSON with `build.version`, then series such as `jvm_memory_used_bytes{application="rwx",area="heap",...,version="..."} <number>`. A collector in the cluster needs the portal's stack and `networkPolicy.monitoringNamespaceLabels`; neither exists now.

## 4. Stack

Owned by the portal; decided 2026-12-02 (VictoriaMetrics, VictoriaLogs, Alloy; the portal's `docs/runbooks/observability-stack.md`) and installed in the local k3d only, production is open. Scope now is metrics and logs; traces come in the next phase. RWX needs nothing from it beyond what section 1 lists: Alloy finds the pod by its container port named `management` and tails its stdout. Locally, with the portal's stack up, `{namespace="rwx"}` in VictoriaLogs and `up{pod=~"rwx.*"}` in VictoriaMetrics are the quick looks. Alerts worth asking for, from RWX's side: pod restarts and OOM, the readiness probe, the IdP and database reachability, and the CNPG backup age.
