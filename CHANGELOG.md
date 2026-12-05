# Changelog

The version of a release is its git tag (`vX.Y.Z`); the history before `v0.1.0` is in git.

## [0.2.0]

### Added
- Wide screens: the Reminders group in the sidebar carries a dot when anything is expired, and its Subscriptions and Licenses sections carry a count pill after the text (nothing at zero, `99+` above 99). The collapsed rail shows the dot on the bell. The label read out by assistive technology is "N expired". Phones keep the count on the bell in the tab bar.

### Changed
- Reminders table: the Expires column no longer shows the "Forever" badge (the cell stays a dash); cards on phones keep it.
- App icon: one SVG (`frontend/public/icon.svg`, also used by the app switcher and the manifest) replaces the PNG set and `scripts/make-icons.sh`; the HTML prototypes under `docs/design/prototypes` are removed.
- Sidebar (shared widgets 0.3.1): the current entry has no accent bracket on its left edge, the hover fill of a group's sections starts at the same edge as the group's, and a row without an icon steps its text in slightly.
- The database pool keeps one idle connection (`minimum-idle: 1`); the maximum is still `database.poolSize`.
- Frontend: `@davydov-vyacheslav/widgets` 0.3.0 -> 0.3.1.

### Fixed
- Collapsed sidebar: the flyout of a group opens next to its icon every time (it used to open away from it or at the top on every second opening), and Escape and the arrow keys work after a mouse click (widgets 0.3.1).

### Documentation
- Local run and rehearsal notes point to the portal's `infrastructure/local/redeploy.sh rwx`; the manifest and icon checks in `docs/dev-notes.md` describe the single SVG icon.
