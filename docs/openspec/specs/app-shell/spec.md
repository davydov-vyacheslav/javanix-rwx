# app-shell Specification

The signed-in frame of the PWA and the use of the shared `@davydov-vyacheslav/widgets` package. Delivered by change `portal-integration` (Phase 7; design in its `design.md` section 5 until archived). Before it the shell was described inside `media` (Navigation shell) and `settings`; those now point here. Visuals: `docs/design/shell-portal.md`, `docs/design/desktop.md`.

## Requirements

### Requirement: Shared shell from md up
From 768px the signed-in app SHALL render inside the widgets `AppShell`: the header with the RWX logo and name, the app switcher, the profile menu, and the left navigation. The navigation tree SHALL be Media (Books, Movies), Reminders (Subscriptions, Licenses) and Settings; activating an entry SHALL change the hash route without a page load (`#/books`, `#/movies`, `#/reminders/subscriptions`, `#/reminders/licenses`, `#/settings`) and the current leaf SHALL carry `aria-current="page"`. RWX's own wide sidebar SHALL NOT exist. Page-level headers and toolbars of the lists stay part of the page.

#### Scenario: Navigate on a wide screen
- **WHEN** the user activates Licenses in the sidebar
- **THEN** the hash becomes `#/reminders/licenses`, the licenses table is shown and the entry is current

#### Scenario: Reach any list in two taps
- **WHEN** the viewport is wide
- **THEN** every list is one activation away in the always-visible sidebar

### Requirement: Phones keep the tab bar and show no portal chrome
Below 768px the app SHALL keep the bottom tab bar (Books, Movies, Reminders, Settings), bottom sheets and the screens' own headers, and SHALL NOT render the app switcher, the widgets header, the widgets drawer or its menu button. Sign out remains in Settings (see `settings`, "Sign out"); there is no account block.

#### Scenario: Phone
- **WHEN** the viewport is 390px wide
- **THEN** the tab bar is shown and no app switcher, drawer button or widgets header exists

#### Scenario: Resize across the breakpoint
- **WHEN** the viewport grows from 390px to 1024px
- **THEN** the tab bar disappears and the widgets shell with the sidebar appears on the same route

### Requirement: Shell data and labels
The shell SHALL show the user from `/me` (display name, avatar) in the profile menu. The profile menu's sign-out SHALL run the identity logout flow. The shell's strings SHALL use the widgets `labelsByLocale` for the user's locale (en, ru, uk). `currentAppId` SHALL be `rwx`. The switcher SHALL be offered only when `GET /api/v1/portal` returns a non-null `appsUrl`, with a static fallback list of RWX itself.

#### Scenario: Sign out from the profile menu
- **WHEN** the user chooses Sign out in the profile menu
- **THEN** the logout flow of `identity` runs and the browser ends on the sign-in page

#### Scenario: Russian locale
- **WHEN** the user's locale is `ru`
- **THEN** header, switcher and profile menu strings are Russian without clipping at 768px

### Requirement: App switcher data
The switcher SHALL read the portal `apps.json` with the widgets' own request (`GET`, no credentials) and cache; the app service worker SHALL NOT cache it. When the file is unreachable and nothing is cached, the fallback list SHALL be shown; the current app SHALL be marked. A failing `apps.json` SHALL NOT block or break the shell.

#### Scenario: Portal unreachable
- **WHEN** `apps.json` cannot be fetched and nothing is cached
- **THEN** the switcher lists RWX only and the rest of the shell works

#### Scenario: Offline later
- **WHEN** the list was fetched before and the network is gone
- **THEN** the cached list is shown

### Requirement: Theme and accessibility parity
The widgets SHALL inherit RWX design tokens (`--bg`, `--surface`, `--surface-2`, `--text`, `--text-2`, `--separator`, `--accent`, `--on-accent`, `--accent-soft`) in light and dark, targets SHALL be at least 44px, focus rings SHALL be visible, and the skip link SHALL reach `main`. Fixed elements of RWX (toast, add button) SHALL stay correctly offset by the widgets sidebar and header.

#### Scenario: Dark theme
- **WHEN** the system theme is dark
- **THEN** the header, sidebar and menus use the dark tokens with no light flash

### Requirement: Signed-out screen
The signed-out screen SHALL keep a decorative header strip and sidebar from `md`, inert and hidden from assistive technology, at the same width as the real sidebar, and SHALL NOT render the widgets shell, switcher or profile menu.

#### Scenario: No jump after sign-in
- **WHEN** a user signs in on a wide screen
- **THEN** the content area keeps its left edge

### Requirement: Package consumption
The frontend SHALL depend on `@davydov-vyacheslav/widgets` at an exact version, installed from GitHub Packages with a token supplied only through the environment or a build secret; no token SHALL be committed or end up in an image layer or CI log. The pinned version is 0.1.2 (LGPL-3.0-or-later).

#### Scenario: Image build
- **WHEN** the Docker image is built in CI
- **THEN** the package is installed using a BuildKit secret and the final image contains no token
