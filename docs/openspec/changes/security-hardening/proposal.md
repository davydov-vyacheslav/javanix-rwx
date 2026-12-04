# Change: security-hardening

Status 2026-12-04: implemented in the working tree (backend only), uncommitted. Brings to RWX the hardening that was done in Pin-map (`service-pinmap`, change `release-polish`), after the backend review of that app. Pin-map is the reference implementation; `infrastructure/scripts/check-shared-copies.sh` shows where the copies of the security code still differ.

## Why

The security code is a copy shared by three apps (RWX, Skill Tree, Pin-map). Pin-map got a full Content-Security-Policy, a body size limit, per-user limits and a stricter login-failure log; RWX had only an image-source policy, no body limit, no per-user bound on its lists, and a creation path of subscriptions and licenses with a small window in which a repeated create could overwrite the stored record.

## What changes

- **Content-Security-Policy**: the full policy (default-src, script-src, style-src, img-src, font-src, connect-src, worker-src, manifest-src, object-src, base-uri, form-action, frame-ancestors) instead of image sources only, and `Referrer-Policy: no-referrer`. The image hosts of the cover redirects stay (the existing requirement is replaced by a broader one).
- **Login-failure log**: the OAuth error code is logged only when it is a standard code; anything else is logged as `other`.
- **Session cookie**: its `Max-Age` follows `spring.session.timeout` instead of a constant.
- **Request body limit**: a body above `rwx.limits.max-body-bytes` (default 1 MB) is answered with 413 `payload_too_large` before the security chain, also for a body of unknown length.
- **Per-user limits**: books, movies, subscriptions and licenses are bounded per user (`rwx.limits.*`); the create that would exceed the bound is answered with 422 `limit_reached`. A repeated create of an existing id is not counted.
- **Create under a race**: a create of a subscription or license takes the user lock like a media create, re-reads the id under it and only then inserts, so two creates of one id cannot overwrite each other.
- **Contract**: additive: the codes `limit_reached` and `payload_too_large`, the 413 response on the body-carrying operations and the 422 on creates.

## Not in this change

Spring Boot and Modulith stay at their versions. No rate limit on the proxy (platform work, see the portal TODO). No change to the frontend (the SPA already handles an unknown problem code generically; translated messages for the new codes are a frontend task, recorded in `docs/TODO.md`).

## Impact

`identity.security.SecurityConfig`, `common` (the filter, `Limits`, `LimitReachedException`, `PayloadTooLargeException`, `ProblemAdvice`), the media and reminders services and repositories, `api/openapi.yaml`, `application.yaml` (documented properties). Files: `tasks.md`, `specs/{platform,identity,media,reminders}/spec.md`.
