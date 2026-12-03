# settings Specification (delta: portal-integration)

Only the sign-out meaning changes. Language, timezone, sources and account data stay RWX components (the widgets `LanguageSelect` and `SettingsPanel` are not adopted).

## MODIFIED Requirements

### Requirement: Account section
Settings SHALL show the signed-in identity read-only (the display name and avatar from `/me`, initials when the avatar is missing or fails to load) and a "Sign out" action. It is the sign-out entry on phones; from `md` the profile menu of the shell offers it too. Sign-out semantics belong to `identity` (local session ended, then the IdP end-session navigation).

#### Scenario: View account
- **WHEN** the user opens Settings
- **THEN** the name and avatar are shown with a Sign out button

#### Scenario: Sign out
- **WHEN** the user taps Sign out
- **THEN** the session is cleared, the browser goes through the IdP end-session URL and the sign-in page is shown
