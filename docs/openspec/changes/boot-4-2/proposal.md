# Change: boot-4-2

Status 2026-12-04: in progress (working tree, uncommitted). Raises RWX from Spring Boot 4.1.2 to 4.2.0 and from Spring Modulith 2.1.2 to 2.2.0, the baseline of Skill Tree and Pin-map and of the shared libraries (`javanix-common-*`, built and tested on Boot 4.2.0).

## Why

- The shared libraries are compiled against Boot 4.2.0 (Spring Security 7.2); wiring RWX to them needs the same baseline. The infrastructure TODO listed the drift of RWX (4.1.2) as the blocker.
- One baseline for the three apps keeps the security fixes of the platform (Spring Security, Tomcat, Hibernate) in step.

## What changes

- `backend/gradle/libs.versions.toml`: `spring-boot` 4.2.0 and `spring-modulith` 2.2.0 (the pins of `service-skills` and `service-pinmap`; the OpenAPI generator, the GraalVM plugin used for `processAot` only, and mapstruct are already the same).
- Code and test fixes that the bump forces (listed in `tasks.md`, each with its reason).
- Docs that name the versions.

## Not in this change

- Wiring RWX to the shared libraries (the next change).
- Any behaviour change: the OpenAPI contract, the JSON shapes, the headers and the persistence stay as they are. No tuning of the JVM flags or of the memory limits.

## Risk

The sessions that the old build stored in `SPRING_SESSION` may not deserialise after the upgrade (the serialised `UserPrincipal` and Spring Security classes can change between 4.1 and 4.2): users sign in again once. RWX is not deployed anywhere yet.
