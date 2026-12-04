# Change: shared-libraries

Status 2026-12-04: implemented in the working tree (backend, chart, CI caller, docs), uncommitted. RWX takes the identity, security and common code that Skill Tree and Pin-map already take from the portal's shared libraries (`infrastructure/shared`, decision `infrastructure/docs/decisions/shared-java-library.md`, published at `https://davydov-vyacheslav.github.io/javanix-infrastructure/maven`). It follows the pilot (Skill Tree) and the second wiring (Pin-map); the recipe is in `infrastructure/docs/runbooks/publish-java-libs.md`. It needed the Spring Boot 4.2 baseline first (change `boot-4-2`).

## What changes

- **Dependencies** (exact versions in `backend/gradle/libs.versions.toml`): `com.javanix.portal:javanix-common-identity:0.1.1` (OIDC login, the session security, the security headers), `javanix-common-web:0.1.1` (problem details with stable codes, the request size limit, the SPA resources, the platform defaults) and, for tests, `javanix-common-testkit:0.1.1` (the IdP stub, the PostgreSQL container, the `Api` helper, the shared ArchUnit rules). The repository is the public Pages site: no credentials.
- **Deleted from the app**: `identity.security` (properties, security configuration, handlers, principal, management-port guard; only `SecurityContextCurrentUserProvider` stays), `identity.internal.oidc` (user service and success handler), the identity exceptions and `ExternalProfile`, `IdentityProblemAdvice`, and in `common` the exceptions, `Problems`, `ProblemAdvice`, `RequestSizeLimitFilter`, `Violation`, `ApiMapping`; `StaticResourcesConfig`.
- **Kept in the app**: users, credentials, `AccountService` (now implementing the one SPI `PortalAccounts`), `UserLock`, `CurrentUserProvider` and its security-context implementation, `/me`, `/settings`, `/portal`, the media, reminders and data source modules, the app's own limits (`rwx.limits.max-books`, `max-movies`, `max-subscriptions`, `max-licenses`), `GoneException` and `DuplicateException` with their own advice, the `sourceUrl` violation helper, and the service-worker aware content security policy through the library's extension points.
- **Property keys** (breaking, one step with the chart): `rwx.auth.idp.*` becomes `portal.auth.idp.*`, `rwx.portal.apps-url` becomes `portal.apps-url`, `rwx.limits.max-body-bytes` becomes `portal.limits.max-body-bytes` (environment variables `PORTAL_AUTH_IDP_*`, `PORTAL_APPS_URL`, `PORTAL_LIMITS_MAX_BODY_BYTES`). What differs from the other apps is said by `portal.security.csp.img-src` and `connect-src` (the cover hosts), `worker-src` and `manifest-src` (`'self'`); there are no public GET paths and no `/api/v1/info` endpoint.
- **Observable behaviour does not change**: the policy as a set of directives, `Referrer-Policy`, cookie names and flags, problem codes and shapes (including the `source` member and the `duplicate` problem), the logout JSON, the management port. New and harmless: a query timeout is a 503 `timeout` problem (it was a plain 500).
- **Sessions**: the serialized principal is a new class (`com.javanix.portal.identity.UserPrincipal`), so sessions stored by an earlier build are unreadable; the app is not deployed yet.
- **CI**: the image job of the thin `ci.yml` caller turns the shared image smoke on (`smoke: true`, `smoke-prop-prefix: PORTAL`), as Skill Tree and Pin-map do.

## Not in this change

- Moving the user and credential entities, `AccountService`, `/me` and the Flyway tables into a library (step 2, after the schema is frozen).
- Tuning the JVM flags or the memory limits.
