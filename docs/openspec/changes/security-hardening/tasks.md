# Tasks: security-hardening

- [x] S1 Proposal and deltas (`platform`, `identity`, `media`, `reminders`)
- [x] B1 `SecurityConfig`: full CSP and `Referrer-Policy`, logged OAuth error code whitelist, cookie `Max-Age` from `spring.session.timeout`. Found in a browser (Chromium, a service worker with a cross-origin cover fetch): `connect-src` governs that fetch, so the cover hosts are in both `img-src` and `connect-src`
- [x] B2 `RequestSizeLimitFilter`, `Limits`, `PayloadTooLargeException`, 413 in `ProblemAdvice`
- [x] B3 Per-user limits in the media and reminders services, `LimitReachedException`, 422 `limit_reached`
- [x] B4 Reminders create under the user lock (race)
- [x] B5 Contract: codes `limit_reached`, `payload_too_large`, 413 and 422 responses (additive); lint valid
- [x] B6 Tests: CSP and Referrer-Policy, Secure cookies behind a proxy, logged codes, body limit, limits, concurrent create
- [x] B7 `check-shared-copies.sh` run; what still differs from the reference is intended: the cover hosts in `img-src` and `connect-src`, `worker-src` and `manifest-src` (PWA) and no `/api/v1/info`; the allow-list entry of rwx needs `--update` with that reason
- [ ] V1 Browser check by the owner: the SPA, the service worker with cached covers, the app switcher, sign-in and sign-out under the new policy
