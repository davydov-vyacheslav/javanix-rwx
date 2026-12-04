# Tasks: boot-4-2

- [x] S1 Proposal
- [x] B1 Versions: Spring Boot 4.2.0 and Spring Modulith 2.2.0 in `backend/gradle/libs.versions.toml` (the only build change: the OpenAPI generator 7.27.0, the GraalVM plugin 1.1.20 used for `processAot` and mapstruct 1.6.3 were already the pins of skills and pinmap; `build.gradle.kts` is unchanged)
- [x] B2 Compile errors and test failures caused by the bump: no compile error and no new deprecation error (`compileJava` and `compileTestJava` pass unchanged). One test failure, fixed in the test only (see Fixes)
- [x] B3 `./gradlew test` with Docker: 690 tests before (4.1.2) and 690 after (4.2.0), 0 failed
- [x] B4 `bootJar` with `processAot` passes (`rwx.jar` 73.8 MB). The image builds from `deploy/Dockerfile` (147 MB; 153 MB before). Run next to a Postgres 17 container: readiness and liveness 200 on 8081, `/actuator/prometheus` 200 with `application="rwx"` and `version`, `/actuator/health` 404 on 8080, `/api/v1/me` 401, SPA and manifest 200, CSP and Referrer-Policy present, the login redirect goes to the IdP with a PKCE flow, a 2 MB body is 413, no missing-module error (the jlink module list still covers the app). Idle RSS 314 MB against 309 MB on 4.1.2, start 7.3 s against 6.1 s (not tuned, `docs/footprint.md`)
- [x] B5 Chart: `helm lint` passes (one info line about the icon), `helm template` with the CI values renders 5 objects, `deploy/ci/chart-checks.sh` passes
- [x] B6 Docs that name the versions (CLAUDE.md, README, project.md, footprint.md); the infrastructure TODO line of the drift ticked; `check-shared-copies.sh` run
- [ ] V1 Owner: a sign-in and a normal session in a browser on the new baseline (the sessions stored by the old build do not deserialise: a user signs in once more; nothing is deployed yet)

## Fixes

1. `ManagementPortTests.redirectUrisFollowTheForwardedHeadersBehindTheProxy` expected exactly `302` for `/oauth2/authorization/idp` and an absolute `Location` after the login callback. Boot 4.2 sets `server.tomcat.servlet.use-relative-redirects` to `true` by default, so `sendRedirect` behind the forwarded-header filter now answers `303 See Other` with a relative `Location` (`/`). A browser follows both the same way and resolves the relative one against the public origin; the `redirect_uri` sent to the IdP and the `post_logout_redirect_uri` are built from the forwarded headers and are still absolute (the test still asserts both). The test now accepts 302 or 303 and `/` or the absolute origin. No application code changed. This is the only observable difference: a status and a header form on a redirect.

## Notes for the owner

- `server.forward-headers-strategy` is deprecated since Boot 4.2.0 and scheduled for removal in 4.4.0 (the app and the shared libraries use `framework`); the replacement is Tomcat's own forwarded-header support or the filter registered by the app. Not changed here; it is a task before Boot 4.4.
