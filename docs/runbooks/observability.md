# Observability

What the app emits and how a monitoring stack picks it up. Contract: `docs/infra-contract.md` sections 6 and 8. The chart ships no Prometheus, Alertmanager, Loki, Grafana or collector; it only has two optional objects, both off by default.

Limits that apply as everywhere: one node, one app replica, RPO 24 h, no point-in-time recovery. Until a stack exists, `kubectl logs`, `kubectl top`, `kubectl get events` and the probes are the observability.

## 1. What the app emits

| Signal | Where | Notes |
|---|---|---|
| Metrics | `http://<release>-metrics:8081/actuator/prometheus` | Prometheus text, no authentication, management port only. JVM, process, Tomcat/HTTP server (`http_server_requests_seconds_*`), Hikari (`hikaricp_*`). Every series carries `application="rwx"` and `version="<app version>"`. No histogram buckets, so latency is a mean (`_sum` / `_count`) and a max, not a quantile. No custom business metrics. |
| Health | `:8081/actuator/health/liveness`, `/readiness` | Used by the kubelet probes. |
| Build info | `:8081/actuator/info` | `build.version`, `build.time`, commit. |
| Logs | stdout, one JSON object per line (Elastic Common Schema) | Set by the chart (`LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`). No secrets, license keys, provider keys or user query text above DEBUG. |
| Traces | none | OTLP is deferred: nothing consumes traces and the exporter dependency is not in the app. The env contract stays reserved. |

Port 8080 (Service `<release>`, the Ingress) has no `/actuator`; the management port is never behind the Ingress. Quick look from a workstation:

```sh
kubectl -n <ns> port-forward svc/<release>-metrics 8081:8081 &
curl -s localhost:8081/actuator/info
curl -s localhost:8081/actuator/prometheus | grep -m3 '^jvm_memory_used_bytes'
```

Expected: a JSON document with `build.version`, then series such as `jvm_memory_used_bytes{application="rwx",area="heap",...,version="..."} <number>`.

## 2. What the NetworkPolicy lets in

With `networkPolicy.enabled` (default) the app pods accept port 8080 from the ingress namespace (`ingress.controllerNamespaceLabels`) and port 8081 only from the monitoring namespace (`observability.namespaceLabels`, default `kubernetes.io/metadata.name: monitoring`). A Prometheus in any other namespace is blocked: set `observability.namespaceLabels` to a label of its namespace. Kubelet probes come from the node and are not filtered; egress is open. The `port-forward` above works regardless, it does not go through the pod network.

## 3. Scraping from a Prometheus operator stack

Both objects are values, off by default:

```yaml
observability:
  serviceMonitor:
    enabled: true
    labels:
      release: kube-prometheus-stack   # the selector your Prometheus uses (serviceMonitorSelector)
  dashboard:
    enabled: true                      # ConfigMap labelled grafana_dashboard: "1" (labelKey/labelValue to change)
```

- The ServiceMonitor selects the app pods' Services and scrapes the port `management` (path `/actuator/prometheus`, every 30 s). It needs the `monitoring.coreos.com/v1` CRD: without it `helm install` fails with a message naming the CRD. Install the operator first, or leave the toggle off.
- Helm decides on the CRD from the API discovery of the cluster, so `helm template` shows the failure unless you pass `--api-versions monitoring.coreos.com/v1`.
- The dashboard (`deploy/helm/rwx/dashboards/rwx.json`) is hand-written: heap, non-heap, request rate by status, 5xx, mean and max latency, Hikari connections, uptime. It is not tested by anything and may drift from the metric names; a panel with "No data" is the signal to fix it. It needs a Grafana whose sidecar watches ConfigMaps with that label in this namespace (kube-prometheus-stack does by default, across namespaces).
- Check: Prometheus UI, Status, Targets: one `<namespace>/<release>/0` target `UP`; query `up{application="rwx"}`.

Without the operator, a plain Prometheus scrape job against `<release>-metrics.<ns>.svc:8081` with `metrics_path: /actuator/prometheus` does the same; the chart needs no change.

## 4. Own stack (described, not shipped)

Intended shape, owned by the shared-infra project and installed as its own Helm releases, not by this chart: kube-prometheus-stack (Prometheus, Alertmanager, Grafana) in namespace `monitoring`, plus Loki with Alloy or Promtail collecting pod stdout (the JSON lines are ECS, parse them as JSON). The chart's selectors are all it needs: the `monitoring` namespace label above and the `app.kubernetes.io/*` labels (section 8 of the contract). This repo does not install it, there are no alert rules, and nothing here is verified against a running stack; the first real stack verifies section 3.

## 5. Rollback

Set both toggles to false and `helm upgrade`; the two objects are deleted, nothing else depends on them.
