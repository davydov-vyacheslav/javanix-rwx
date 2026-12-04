# Memory footprint of the rwx image

Recipe and method come from the sibling repository (skills `docs/footprint.md`, sections 5 and 6); this note holds rwx's own numbers. Date of the runs: 2026-12-03.

## Environment

Portal k3d on an arm64 Docker Desktop host, namespace `rwx`, JDK 25 (Temurin), Spring Boot 4.1.2, one replica, Postgres of the portal. Values: `deploy/local/values-local.yaml`. No CPU limit.

## What changed

1. Spring AOT: `org.graalvm.buildtools.native` is applied only so that `bootJar` runs `processAot` (`--management.server.port=8081` is passed to it) and packs the output; runtime flag `-Dspring.aot.enabled=true`. Test-AOT tasks are disabled (rwx tests pass either way; they are off to keep ArchUnit seeing plain classes, as in skills). `ENV MANAGEMENT_SERVER_PORT=8081` in the Dockerfile, no default in `application.yaml`. `ManagementPortGuard` (new, `identity.security`) fails startup when the actuator would share the app port.
2. Serial collector with `-Xmx128m` and `-Xss512k`. Live set on the public endpoints: 30 to 38 MB (young collections go 52M to 38M, full collections 39M to 30M). The skills rule (2.5 times the live set, at least 96m) gives 96m; 128m is kept as headroom because the authenticated paths (Caffeine caches, provider clients, scheduler with real reminders) were not exercised.
3. `-XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20`.
4. `-XX:+ExitOnOutOfMemoryError` (safety).
5. jlink runtime on `eclipse-temurin:25-jdk-alpine` (jdeps module list plus the reflective ones, 23 modules including `java.net.http`, `jdk.crypto.ec`), `alpine:3` runtime, uid 10001. Image 457 MB before, 153 MB after (`docker images`).

Not taken (outside the agreed scope): `-XX:TieredStopAtLevel=1`, compact object headers, metaspace, code cache and direct-memory caps. NMT shows what they would address: code cache 56 MB committed, symbols 23 MB, class space 18 MB (committed, total 274 MB at 297 MB RSS).

## Method

`soak.sh`-style run per variant (not committed): pod ready, 60 s idle, 3 warm-up passes, then 6 rounds of 1950 requests (8 parallel curl) over public routes: the SPA shell and static files through the Ingress (`/`, `/index.html`, `/manifest.webmanifest`, a missing asset), `/api/v1/portal` (200), `/api/v1/me`, `/api/v1/media`, `/api/v1/settings` (401), `/oauth2/authorization/idp` (302), and the actuator on 8081 (health, readiness, prometheus, info). RSS is `VmRSS` of PID 1, `VmHWM` the peak; `kubectl top` is the cgroup working set at the end.

## Results (MiB, one run per variant)

| Variant | Image | Idle 60 s | Soak median | Highest RSS | kubectl top at end |
|---|---|---|---|---|---|
| Old: JRE image, `MaxRAMPercentage=70`, no AOT | 457 MB | 329 | 381 | 383 | 361 |
| A: JRE image, AOT only | 458 MB | 347 | 406 | 413 | 455 |
| B: A + serial GC, `-Xmx128m`, `-Xss512k` | 458 MB | 343 | 402 | 413 | 390 |
| C: B + heap-free ratios | 458 MB | 345 | 406 | 417 | 395 |
| D (final): C on the jlink alpine image | 153 MB | 281 | 319 | 350 | 295 |

Reading: on the full JRE image none of the three flag levers lowered RSS (A to C are within the run-to-run noise of about 10 MB; the old row has a smaller idle heap only because G1 was sized at 70% of 768Mi and not touched by this load). The drop comes from the jlink runtime (C to D: minus 64 MB idle, minus 87 MB soak median). The cause was not isolated (a smaller module set, no CDS archive, musl; the skills notes found musl against glibc neutral). Serial GC does lower `kubectl top` (cgroup, includes page cache) from 455 to 390; the heap-free ratios made no visible difference here. Old against final: minus 48 MB idle, minus 62 MB soak median, minus 33 MB highest. The earlier reading of about 440 MiB on the old pod (26 h up, real use) is not comparable with this synthetic load. One NMT run on the final stack (idle 290, highest 352) is the source of the breakdown above.

## Chart values (rules of skills section 5)

Soak median 319 MiB gives request 320Mi; highest 350 MiB times 1.25 is 437 MiB, limit 448Mi. CPU request stays 250m (observed use 8 to 28 m, so it is high, left alone as agreed). `javaOpts` is empty; the chart now emits `JAVA_TOOL_OPTIONS` only when it is set (an empty value used to override the image's flags).

## Not covered

Signed-in traffic (media lists, search through provider REST clients over TLS, reminders scheduler, Caffeine caches, session writes): the live set and RSS there are unmeasured, so heap and limits are provisional. Provider TLS from the jlink runtime was not exercised (modules `jdk.crypto.ec` and `java.net.http` are present; the app starts clean with no warnings or errors). amd64 not measured. Re-measure after the first deploy and with a signed-in session.

## After the move to Spring Boot 4.2.0 and Modulith 2.2.0 (2026-12-04, not tuned)

Quick comparison on an amd64-or-arm64 Docker Desktop host, plain `docker run` of the image next to a Postgres 17 container, no memory limit, 60 s idle after the start, the same flags: image 153 MB before and 147 MB after; `VmRSS` 309 MB before (4.1.2) and 314 MB after (4.2.0), `RssAnon` 277 and 281 MB; start 6.1 s and 7.3 s. The numbers are within the run-to-run noise of this document (about 10 MB); nothing was changed to the flags. A soak run on the portal k3d is the owner's step before the first deploy.

