# Tasks: shared-libraries

- [x] S1 Proposal and spec deltas (`platform`, `identity`)
- [x] B1 Gradle: the repository, the catalog pins, the three dependencies
- [x] B2 Delete the copies the libraries own; `AccountService` implements `PortalAccounts`; imports of `UserPrincipal`, `ExternalProfile` and the exceptions; the app advice for `GoneException` and `DuplicateException`; `Limits` keeps the four per-user bounds
- [x] B3 Properties: `application.yaml`, test properties and tests use `portal.*`; the content security policy through `portal.security.*`
- [x] B4 Tests: the test kit from the library, the moved tests removed, `ArchitectureTests` on `PortalArchitectureRules` (the frozen store regenerated once), `ModulesTests` green
- [x] B5 `bootJar` with AOT, `docker build` from the public repository, the shared image smoke, observable behaviour compared
- [x] C1 Chart: ConfigMap keys, the secret file name, the chart checks, `.env.example`; `helm lint`, `helm template`, kubeconform
- [x] C2 CI caller: `smoke-prop-prefix: PORTAL`; `smoke: false` stays until the shared script accepts extra env (`SMOKE_EXTRA_ENV`) and an optional info path (`SMOKE_INFO_PATH`)
- [x] D1 Docs: `infra-contract.md`, `CLAUDE.md`, `dev-notes.md`, `deploy.md`, `REVIEW_LESSONS.md`, the specs that name the old keys
- [x] I1 infrastructure: the `rwx` section of the recipe; `check-shared-copies.sh` with three wired apps; the TODO line
