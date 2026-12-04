# reminders specification (delta: security-hardening)

## ADDED Requirements

### Requirement: Item limit
The number of live subscriptions and of live licenses of one user SHALL be bounded (`rwx.limits.max-subscriptions`, `rwx.limits.max-licenses`, see the platform requirement "Per-user limits"). Create SHALL answer 422 `limit_reached` when a new record would pass the bound; the bound is checked after the answer for an existing id.

#### Scenario: Subscription bound reached
- **WHEN** a user has as many live subscriptions as the bound and creates another
- **THEN** the response is 422 `limit_reached` and nothing is stored

### Requirement: Create is idempotent under a race
Two creates of the same id of one user that run at the same moment SHALL yield exactly one 201 and one 200 with the record of the first; the second SHALL NOT overwrite it. A create takes the user lock, answers an existing id (200, or 410 for a tombstone) and only then inserts.

#### Scenario: Two creates of one id
- **WHEN** two creates of the same id with different names run concurrently
- **THEN** one answer is 201, the other is 200 with the same name, and the stored record has that name
