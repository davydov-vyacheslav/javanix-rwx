# media specification (delta: security-hardening)

## ADDED Requirements

### Requirement: Item limit
The number of live books and of live movies and series of one user SHALL be bounded (`rwx.limits.max-books`, `rwx.limits.max-movies`, see the platform requirement "Per-user limits"). Create SHALL answer 422 `limit_reached` when a new item would pass the bound; the check runs under the user lock together with the duplicate checks, after the answer for an existing id, so a repeat is never refused.

#### Scenario: Book bound reached
- **WHEN** a user has as many live books as the bound and creates another
- **THEN** the response is 422 `limit_reached` and nothing is stored

#### Scenario: Movies are counted apart
- **WHEN** the book bound is reached
- **THEN** a movie can still be created
