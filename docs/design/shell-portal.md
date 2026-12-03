# Portal shell design (portal-integration, task F1)

Scope: the signed-in and signed-out frame of the PWA once the shared `@davydov-vyacheslav/widgets` package supplies the wide-screen shell. Source of truth for the behaviour: `docs/openspec/changes/portal-integration/specs/app-shell/spec.md` and `design.md` section 5. Sources read for this design: widgets `src/{AppShell,AppHeader,AppSwitcher,ProfileMenu,SideNav,labels,useWide}.ts(x)`, `src/styles.css`, README, CLAUDE.md; RWX `frontend/src/features/shell/AppShell.tsx`, `components/{Toast,Sheet,ConfirmDialog,useScrollLock}`, `index.css`, `theme.css`. Where this file differs from `desktop.md` sections 2 and 10, this file wins (listed in section 13).

Picture: `prototypes/shell-portal.html` (real tokens through `theme.css`, a copy of the widgets stylesheet rules it uses; `?model=contained|page`, `?lang=ru|uk`, `?theme=dark`). It was written without a browser: see "Verification status" at the end.

## 0. Decisions at a glance

| # | Decision | Why (short) |
|---|---|---|
| 1 | Wide (>= 768px): widgets `AppShell` with header, switcher, profile menu, sidebar. No RWX sidebar. | Owner decision, spec |
| 2 | Phones (< 768px): RWX layout exactly as today (bottom tab bar, no header, no switcher, no drawer, no menu button). **No `hideChrome`**: RWX renders its own phone layout and mounts the widgets only when `useWide()`. | `hideChrome` would still wrap the phone layout in a widgets `<main>`: two `main` landmarks (RWX's own scroll region is a `<main>`), an extra wrapper and no benefit. Same visible result. |
| 3 | Scroll model: **the shell is viewport-high and `main` is the one scroll container** (contained), the same model as the phone. The widgets default (page scroll) is not used. | Section 4 |
| 4 | Tokens: no adapter; the widgets read RWX's names. One token value changes (`--accent-soft`, light) for AA. | Section 5 |
| 5 | Toast and FAB keep their rules; the sidebar width comes from one variable. | Section 6 |
| 6 | The hash router and the widgets skip link collide; RWX ignores non-route fragments, the widgets should stop writing the fragment. | Section 7 |
| 7 | The sidebar keeps every list one activation away only if the widgets expose `defaultExpandedIds`. | Section 3 |
| 8 | Signed-out wide screen: decorative sidebar plus a decorative brand strip, neutral "Sign in" button. | Section 8 |
| 9 | Phones reaching other apps or the profile menu: a later redesign, not designed here. | Section 12 |

## 1. The two frames

```
Phone, < 768 (unchanged)                 Wide, >= 768 (new)
+------------------------+               +---------------------------------------------------+
| (safe area top)        |               | [R] RWX                          [grid]  (avatar) |  header 56 + inset, z 20
| screen header (own)    |               +----------+----------------------------------------+
|                        |               | (shelf)  |  Books                       [ + Add ] |
|   scroll region (main) |               |  Media v |  [search]                [Filters (1)] |
|                        |               |   Books  |  +-table header (sticky, top 0)--+     |
|                        |               |   Movies |  | rows ...                       |     |
|                        |               | (bell)   |  |                                |     |
+------------------------+               |  Reminders v  scroll container = main           |
| tab bar (+ safe bottom)|               | (gear) Settings                                  |
+------------------------+               +----------+----------------------------------------+
 no widgets chrome at all                 sidebar 14rem, own scroll if taller than the viewport
```

- Breakpoint: 768px, the existing RWX `useWide()` (`matchMedia('(min-width: 768px)')`). The widgets read the same query internally. RWX mounts `AppShell` only when wide, so the widgets' own `wide` is always true inside it and its drawer and menu button never render. That is how "no drawer" is achieved without a package change.
- iPhone landscape (844 and wider) is "wide" by this rule, as it already is for RWX's own sidebar. The header costs 56px of a 390px viewport there. Accepted for now; checked in F4 and a candidate for the phone redesign (section 12), not a reason to change the breakpoint (every `md:` Tailwind class in the app would have to move with it).
- Crossing the breakpoint (iPad split view, desktop window resize) swaps the tree, so the screens remount: transient UI state (an open sheet, text in the search field) is lost, server data is kept (TanStack Query) and filters are persisted. Scroll offsets live in a ref above both trees and are restored after the swap (section 4). Accepted: the crossing is rare. A seamless variant needs the widgets to keep one tree (section 11, ask 9).

## 2. Header (wide only)

Contents, left to right, from the widgets as they are:
- Brand: RWX app icon 28px (`/icon-192.png`, decorative, `logo` prop) and the text "RWX" (17/22 semibold, `appName`). Not a link, not a heading (each page keeps its own `h1`). Same in en, ru, uk.
- Right: switcher button (grid glyph, 44px, accessible name from `labels.apps`) shown only while `appsUrl` is known; profile button (user avatar 32px in a 44px target, name `Account: <displayName>`). No `actions` slot content: page actions (Add, search, filters) belong to the page.
- Height 3.5rem plus `env(safe-area-inset-top)`, `surface` fill, 1px `separator` underline, sticky `top:0`, `z-index: 20`. Left and right paddings include the horizontal safe-area insets.

Profile menu content (decision): who is signed in (avatar, "Signed in as", display name, ellipsis for long names) and **Sign out**. No `profileLinks`: Settings is already in the sidebar, a second path is the over-organization the product avoids. Sign out runs the identity logout flow and ends on the sign-in page by full navigation (spec).

Switcher panel: the list from `apps.json` (RWX marked current by a dot and weight, not colour alone), RWX-only fallback. App names and descriptions come from `apps.json` and are not translated by RWX (portal data; an ask for localized descriptions is out of scope).

Popover behaviour from `md` up: anchored under the button, `min-width 14rem`, `max-width 22rem`, `z-index 30`, 120ms pop, Escape closes and returns focus, arrow keys move. Below `md` the widgets turn panels into full-width fixed sheets; RWX never mounts them there.

Header states: `/me` pending: the existing splash, the shell is not mounted. `/me` failed: existing "Can't reach the server" panel (no shell). Avatar missing: the letter disc (widgets). **Avatar fails to load** (offline, CSP, GitHub down): the widgets render an `<img alt="">` with no error fallback, i.e. an empty 32px circle on a 44px button. See ask 8. `GET /portal` pending, failed or `appsUrl` null: no switcher button at all (no placeholder, nothing jumps because the button area is only 44px at the far right). `apps.json` unreachable: the fallback list (RWX only); cached list offline.

## 3. Navigation tree

Tree handed to the widgets (`nav`), ids are stable and used by tests:

| id | Level | Label key (en / ru / uk) | Icon (24px) | `href` |
|---|---|---|---|---|
| `media` | group | `nav.media` Media / Медиа / Медіа | shelf | none |
| `books` | leaf | `nav.books` Books / Книги / Книги | none | `#/books` |
| `movies` | leaf | `nav.movies` Movies / Фильмы / Фільми | none | `#/movies` |
| `reminders` | group | `nav.reminders` Reminders / Напоминания / Нагадування | bell | none |
| `subscriptions` | leaf | `reminders.subscriptions` | none | `#/reminders/subscriptions` |
| `licenses` | leaf | `reminders.licenses` | none | `#/reminders/licenses` |
| `settings` | leaf | `nav.settings` Settings / Настройки / Налаштування | gear | `#/settings` |

- `activeNavId`: tab `reminders` gives the segment id (`subscriptions` | `licenses`), any other tab gives its own id. The groups never carry `aria-current`.
- `onNavigate(item, event)`: `event.preventDefault()`, then the existing `onTab` / `openSegment`. The `href` stays so the entries are real links (copy link, middle click, VoiceOver "link"). Activating the current leaf scrolls the region to the top (existing behaviour).
- Differences from `desktop.md` section 2, all consequences of using the widgets tree as it is: the group rows (Media, Reminders) are disclosure buttons with a chevron and **no longer navigate** (before, Media opened the last used media tab and Reminders opened the Reminders tab); the leaves already reach every list. The sub-items carry no icons (as before) and are indented by the widgets (24px label start under a 44px parent label start; the old `pl-9` aligned them under the parent label). The current leaf gets the widgets' accent fill plus a 3px inset bar on the left, a second non-colour cue that RWX did not have. Non-current items use `text` ink, not `text-2` as before. All three differences are cosmetic and accepted.
- **Always expanded.** `desktop.md` rule: every list one activation away, never an accordion. The widgets `SideNav` starts only the groups containing the active leaf open (the user can collapse any group, and the choices reset on navigation), and `AppShell` does not pass `defaultExpandedIds` through. Without it Licenses is two activations away from Books (expand Reminders, then Licenses). Ask 2 closes it (one prop). If the ask is declined, the fallback is accepting two activations for the inactive group on wide screens (the app-shell spec scenario "Reach any list in two taps" still holds; the stricter "one activation" in `desktop.md` does not).
- Sizes: leaves and groups 44px, 15px text, no truncation expected: the longest label with icon and chevron, "Напоминания" / "Нагадування" (11 characters, about 95px at 15px semibold), has about 128px (224 minus 16 panel padding minus 24 item padding minus 24 icon, 8 gap, 16 chevron, 8 gap). The longest leaf, "Subscriptions" / "Подписки" / "Підписки", about 105px of 160. `truncate` stays as the widgets' own fallback.
- Keyboard: Tab order is skip link, header (switcher, profile), sidebar items, main. Enter and Space activate. The groups are buttons with `aria-expanded`.

## 4. Scroll model (the main risk, settled)

**Conflict.** Widgets: the page scrolls (`.pw-shell` and `.pw-frame` are `min-height: 100dvh`, the header and sidebar are `position: sticky`). RWX: `h-dvh overflow-hidden` with one scroll region (`main`) that owns per-tab offsets, scroll-to-top on the current tab, the sheet scroll lock (`html[data-scroll-locked] main`), `scrollbar-gutter`, `overscroll-contain` and sticky `top-0` table headers and phone toolbars.

**Decision: contained.** On wide screens the shell is exactly one viewport high, the header and sidebar do not scroll, and the widgets' `main` is the single scroll container. Reasons:
1. The phone already is this model (inner region above the tab bar, which must stay put). One scroll model in the app means `DataTable`, the list toolbars, the offsets and the lock keep working unchanged and phone and wide code do not diverge.
2. Page scroll would put every sticky element at `top: calc(var(--pw-header-h) + env(safe-area-inset-top))`: table header, toolbars, anything added later, all depending on a package-internal variable. In the contained model they stay `top-0`.
3. Per-tab offset memory, scroll to top, the scroll lock (the widgets lock `html` with a different attribute, `data-pw-scroll-locked`, which RWX sheets do not set) and `scrollbar-gutter: stable` are all `main`-based today; page scroll would rewrite them.
4. On iPad and iOS the page does not rubber-band under a fixed header and sidebar (`overscroll-behavior: contain` on the region), which matches the installed-app feel.
Rejected: page scroll with offset variables (above); a package fork (never).

**How, interim (works with the package as it is; no widgets change).** `AppShell` takes `className`, applied to the root (`pw pw-shell`). RWX adds, in `index.css`, after the widgets stylesheet (the class selectors have two classes, so they beat the single-class widgets rules whatever the order):

```css
.rwx-shell { height: 100dvh; overflow: hidden; }
.rwx-shell .pw-frame { height: 100dvh; min-height: 0; }
.rwx-shell .pw-main { overflow-y: auto; overscroll-behavior: contain; min-height: 0;
  padding-right: env(safe-area-inset-right); padding-bottom: env(safe-area-inset-bottom); }
```

Rules that follow:
- The widgets `main` replaces RWX's own `main` on wide screens, so RWX never nests two. RWX's phone layout keeps its own `<main>` region. The tab panes live in one `div` (the "column", `mx-auto max-w-[var(--column-w)]`, unchanged) rendered in both trees.
- **Region ref.** The region is `columnRef.current.closest('main')`, in both trees, so RWX needs no ref into the widgets (ask 1 replaces it with `mainRef`). Offsets (`useRef`) stay above both trees; the restore effect depends on `[tab, wide]` so a breakpoint crossing restores the offset into the new region.
- **No top padding on main** on wide: the header owns the top safe area. RWX's `pt-[env(safe-area-inset-top)]` and left padding apply to the phone region only. Right and bottom insets are kept on wide (iPhone landscape, iPad home indicator); the left inset belongs to the sidebar (ask 3).
- Sticky inside main: table header `top-0` (unchanged), phone toolbars `top-0` (phone only). The table header therefore sits flush under the 1px header line. Page title and toolbar scroll away as today (`desktop.md` section 3).
- `scrollbar-gutter: stable` and `html[data-scroll-locked] main { overflow: hidden }` already match the widgets' `main` (element selector), so a sheet or dialog still freezes the list behind it without layout shift.
- Sidebar: the widgets give it `position: sticky; top: header; max-height: 100dvh - header; overflow-y: auto`. Inside the fixed-height body it simply fills the column and scrolls itself if the window is shorter than the tree (about 400px of tree: only a window under about 460px high).
- Z-order: header 20 above the region content (the sticky table header is 10 and cannot meet it, the scrollers do not overlap), popovers 30, sheets 40, toast 50, confirm dialog and skip link 60 (section 6).
- Dialogs and sheets are viewport-fixed and cover header and sidebar with the scrim, as they covered the sidebar before. The header and sidebar are not made `inert`: the sheets and `ConfirmDialog` already trap Tab and set `aria-modal`.

## 5. Theme tokens

The widgets read RWX's names on `:root`, so nothing is adapted; the table is the whole mapping (the widgets alias `--pw-*` with fallbacks, so a missing RWX token degrades to a neutral colour instead of breaking):

| Widgets alias | RWX token | Note |
|---|---|---|
| `--pw-bg` | `--bg` | page behind the shell |
| `--pw-surface` | `--surface` | header, sidebar, panels |
| `--pw-surface-2` | `--surface-2` | hover and current-app fill |
| `--pw-fg` | `--text` | |
| `--pw-fg-2` | `--text-2` | |
| `--pw-line` | `--separator` | drawn as 1px in the widgets, 0.5px elsewhere in RWX (cosmetic, ask 7) |
| `--pw-accent`, `--pw-on-accent`, `--pw-accent-soft` | same names | |
| `--pw-scrim` | `--scrim` | only the unused drawer |
| `--pw-radius` 12px, `--pw-radius-sm` 8px | `rounded-md`, `rounded-sm` | equal |
| `--pw-ease` | `--ease-sheet` | equal value |
| `--pw-header-h` 3.5rem, `--pw-sidebar-w` 14rem | none | sidebar width equals the old `--sidebar-w` |
| `--pw-shadow` `0 8px 28px .18` | `shadow-dialog` is heavier | popovers stay lighter than dialogs, kept |

Dark follows `prefers-color-scheme` through RWX's own block, because the widgets resolve `var(--bg, ...)` at `:root`; there is no flash: both sets exist in the first stylesheet. The `data-theme` override in `theme.css` is prototype-only today and the widgets tolerate it; Phase 8's rewrite keeps the names.

**Glue (the only new variable usage), `frontend/src/index.css`:** `--sidebar-w: var(--pw-sidebar-w, 14rem);` so the toast offset, `App.tsx` and `LoginPage` follow the widgets' width from one place. Import order: `import '@davydov-vyacheslav/widgets/styles.css'` after `index.css` in the entry file.

**Contrast (WCAG AA), shell pairs computed from `theme.css`:**

| Pair | Light | Dark | Verdict |
|---|---|---|---|
| `text` on `surface` (nav, menu) | >= 12:1 | >= 12:1 | pass |
| `text-2` on `surface` (profile "Signed in as", app description) | >= 6:1 | >= 6:1 | pass |
| `accent` on `surface` (focus ring, current leaf on plain, link) | 5.2:1 | 7+:1 | pass |
| **`accent` on `accent-soft` (current nav leaf, 15px semibold, not "large")** | **4.47:1** | 6.5:1 | **fails light by 0.03** |
| `on-accent` on `accent` (skip link, letter avatar, Sign in button) | 5.2:1 | 8.4:1 | pass |
| `accent` marker dot on `surface-2` (current app) | 4.2:1 | 5+:1 | pass (non-text >= 3:1) |

The failing pair is already in RWX today (its own sidebar and the active filter button use `bg-accent-soft text-accent`), so this is an existing defect the shell makes more visible. Fix, one token value (light only): `--accent-soft: #fff1e6` (was `#fdebdd`), giving `accent` on it 4.68:1. The fill gets slightly paler; the current item stays recognisable by text colour, weight and the widgets' 3px bar. Alternative if the owner wants the stronger fill: darken `--accent` to `#bd3f0b` (about 4.6:1 on the old fill, also better on white). Not applied here (no app code); frontend-dev applies it in F3 and the token snippet in `theme.css` and `design-system.md` follows. Decorative dimmed text of the signed-out sidebar stays exempt.

**Cascade conflict (real, found in the stylesheet).** The widgets stylesheet is unlayered and contains `.pw :focus-visible { outline: 2px solid accent; outline-offset: 2px }`. The RWX content sits inside `.pw-shell`, so this rule (specificity 0,2,0, unlayered, therefore above every Tailwind layer) overrides RWX's own focus rules for all content on wide screens: `[data-pointer-focus]:focus-visible { outline: none }` (no ring after a pointer-driven focus return, `focusQuietly`), `-outline-offset-2` on table buttons (inset ring), `focus-visible:outline-none` on the Settings selects and the card open area. `.pw { font-size: 15px; line-height: 20px; color }` also reaches the content (harmless, same values as `text-body` and `text`).
- Interim fix in RWX (no package change): import the stylesheet into a layer in `index.css`, declared between base and components, and move the pointer-focus rule out of `base`:
  ```css
  @layer theme, base, widgets, components, utilities;
  @import 'tailwindcss';
  @import '@davydov-vyacheslav/widgets/styles.css' layer(widgets);
  ```
  (The CSS `layer()` import, the layer order and Tailwind 4's handling are to be verified in F3: the visible test is "mouse-open a table row, close the dialog, no ring on the row button".) With the layer, utilities and `components` beat the widgets, preflight (base) is below them, so `.pw-iconbtn` and the other `pw-` rules keep their look. The `[data-pointer-focus]:focus-visible` rule moves from `@layer base` to `@layer components`.
- Proper fix: ask 4 (scope the rule to the chrome).

## 6. Fixed elements and z-index

| Element | Position | Wide rule | Phone rule | z |
|---|---|---|---|---|
| Widgets header | sticky top of the frame | above the region, never overlaps content | not mounted | 20 |
| Switcher and profile panels | absolute under their buttons | `md` popover | not mounted | 30 |
| Table header, phone toolbars | sticky `top-0` in the region | `top-0` | `top-0` | 10 |
| List FAB | fixed bottom-right | **not rendered from `md`** (Add is in the page header, `desktop.md` section 5), so the sidebar and header offsets do not apply | unchanged, above the tab bar | 20 |
| Sheets, dialogs | fixed, viewport | centered in the viewport, over header and sidebar | bottom sheet | 40 |
| Toast | fixed bottom | centered in the content area: `left: var(--sidebar-w)`, `bottom: 1.5rem` plus `env(safe-area-inset-bottom)`; the header is irrelevant at the bottom | `5rem` above the tab bar plus inset | 50 |
| Update toast (service worker) | same component | same | same | 50 |
| ConfirmDialog | fixed, viewport | over sheets | same | 60 |
| Skip link | absolute, shown on focus | top-left of the header | not mounted | 60 |

Rules: a new fixed element on wide screens offsets horizontally by `--sidebar-w` only and never reserves anything at the top (the header is not fixed content, it is a flex sibling of the region in the contained model); anything that must stay under the header belongs inside the region. This closes the `docs/TODO.md` Phase 5 note. Only change: the toast's wide `bottom` gains the bottom inset.

## 7. Hash router and the skip link

The widgets skip link is `<a href="#<useId>-main">`. RWX routes on `location.hash` (`#/books`): `useTab.onHash` maps any first segment it does not know to Books, so activating the skip link would rewrite the URL and switch the user to Books. Interim (RWX side, F3): `onHash` and `useReminderRoute` treat a hash that does not start with `#/` as a fragment, not a route, and ignore it (an empty hash keeps its "launch tab" meaning). The fragment then simply scrolls to and focuses the `main`. Ask 5 removes the need: the skip link should be a button that focuses `main` (`tabIndex=-1`) without touching the URL.

## 8. Signed-out screen (supersedes `desktop.md` section 10 where listed)

From `md`: same structure as before: decorative inert sidebar (`aria-hidden`, `inert`, no `nav`, 40% opacity, width `--sidebar-w` = 14rem, same borders and labels as the real one), panel centered in the rest. Added: a **decorative brand strip** the height of the real header (3.5rem plus inset, `surface`, 1px `separator`, the 28px icon and "RWX", 40% opacity, `aria-hidden`, `inert`, no switcher, no avatar). Reason: the spec only fixes the left edge ("no jump after sign-in"), but without the strip the whole frame drops 56px when the header appears and the sidebar starts 56px lower. The strip is not the widgets shell and carries no controls, so the spec's "SHALL NOT render the widgets shell, switcher or profile menu" holds; the spec line "decorative sidebar at the same width" gains "and a header strip of the same height" (owner confirmation, question 2 below). Phones: the panel alone, no strip, no tab bar (unchanged).

Panel content (all other rules of `desktop.md` section 10 stand: icon 160/192, hidden `h1`, `login.required`, install link, states):
- Button: **neutral "Sign in"**, no provider mark, no icon. `bg-accent text-on-accent` (5.2:1 light, 8.4:1 dark) instead of the previous `bg-ink text-bg` that imitated the GitHub button; it is the only action on the screen and accent is the app's action colour. `min-h-12 rounded-md font-semibold`, full column width, a plain `<a href="/oauth2/authorization/idp">`. Redirecting state: an 18px spinner before the label, `aria-disabled`, restored on `pageshow`. Offline: `login.offline` notice and the button `aria-disabled` at 60%. Error (`?error`): the existing `role=alert` box.
- Strings: `login.signIn` Sign in / Войти / Увійти (was "Sign in with GitHub"); `login.note` First time here? Signing in creates your account. / Впервые здесь? Вход создаст аккаунт. / Вперше тут? Вхід створить обліковий запис. (the sentence "RWX uses GitHub only to sign you in" is dropped: the user now meets the portal's own sign-in page first, and RWX must not describe the upstream; this also retires `desktop.md` open question 5). Lengths: ru "Войти" and uk "Увійти" are shorter than the English label; the note wraps (`text-foot`, never fixed height).

## 9. States of the shell

| State | Header | Sidebar | Content region |
|---|---|---|---|
| Empty | not applicable (the shell has no data) | always shown | the page's own empty state |
| Loading | splash until `/me` answers (no ghost shell); then the shell at once, switcher appears when `/portal` answers | shown | the page's skeleton rows |
| Offline | unchanged; switcher from the widgets' `localStorage` cache or the RWX-only fallback; avatar may be blank (ask 8) | unchanged | the page's banner above its toolbar (`desktop.md` section 8); the shell shows no banner of its own |
| Sync pending, sync error | none (never in the header: the header is portal chrome shared by apps, the status belongs to RWX data) | none | banner above the toolbar and row dots as in `desktop.md` section 8 |
| Push denied | none | none | Settings row only ("Blocked"), never the profile menu |
| `apps.json` error | RWX-only list, no error UI | shown | unaffected |
| `/portal` null | no switcher button | shown | unaffected |
| `/me` unreachable (not 401) | no shell: "Can't reach the server" panel | none | existing |
| Session expired mid-use | the next request answers 401, the app returns to the signed-out screen | | existing behaviour |

## 10. ru and uk at 768px

At 768: sidebar 224 plus content 544. Header: only the brand text "RWX" and two icon buttons, so no translated visible text can overflow it. Panels: profile panel 14rem to 22rem, `signedInAs` "Вы вошли как" / "Ви увійшли як" (13px, about 90px), name ellipsised, "Выйти" / "Вийти". Switcher: "Нет доступных приложений" / "Немає доступних застосунків" (24-27 characters) wraps inside the 14rem panel (`pw-empty` is a paragraph). Skip link: "Перейти к содержимому" / "Перейти до вмісту" grows to the text (absolute, no wrap constraint). Accessible names of the icon buttons are long but invisible. Nav labels: section 3. All of it fits without a package change; the F4 pass confirms at 768 with real strings.

## 11. Asks to the widgets package (portal-side; do not edit the widgets repo from RWX)

Numbering is used by the F3 notes. "Interim" = what RWX does until the ask lands; none of them blocks F3 starting against the `file:` tarball.

| # | Ask | Priority | Interim in RWX |
|---|---|---|---|
| 1 | Contained scroll mode: prop `scroll="main"` (default `"page"`, nothing changes for other apps). It adds the three declarations of section 4 under a package class (`pw-shell--contained`) and makes `.pw-main` the scroller. Plus a `mainRef` (or `onMainScroll`) so the app can read `scrollTop`. | high | the `.rwx-shell` overrides and `closest('main')` |
| 2 | Pass `defaultExpandedIds` (or a boolean `expandAll`) from `AppShell` to `SideNav`. `SideNav` already supports it; only the pass-through is missing. | high (decides "one activation to any list") | none; fallback: inactive group costs two activations |
| 3 | Safe-area insets in landscape: `.pw-sidebar` gets `padding-left: calc(env(safe-area-inset-left) + .5rem)` and a width that includes the inset; `.pw-main` gets right and bottom insets. Today only the header handles insets, so a notched phone in landscape puts the sidebar under the notch (RWX's current sidebar has the same flaw). | medium | RWX adds right and bottom padding to main; the sidebar left inset waits |
| 4 | Scope `.pw :focus-visible` to the chrome (`.pw-header, .pw-sidebar, .pw-drawer, .pw-popover` descendants), and ship the stylesheet in a named cascade layer (documented order: after base, before components). The rule currently overrides the host app's focus styling for everything rendered in `main`. | high | the layer import and moving the pointer-focus rule (section 5) |
| 5 | Skip link: a button that focuses `main` (`tabIndex={-1}`) and does not write a fragment into the URL. | medium | hash handler ignores non-route fragments (section 7) |
| 6 | Document `--pw-header-h`, `--pw-sidebar-w` and the `pw-*` class names the app may override as public API, with a note in the README. | medium | RWX reads `--pw-sidebar-w` with a 14rem fallback |
| 7 | Cosmetic parity: a `--pw-hairline` width variable (default 1px, RWX sets 0.5px); sub-item indent aligned with the parent label when the parent has an icon. | low | accept |
| 8 | Avatar: on `img` error fall back to the letter disc (`onError`). | low-medium | blank circle when the avatar cannot load |
| 9 | Keep one tree when `hideChrome` toggles (render the frame always, hide header and sidebar with `hidden` or `display: none`), and export `useWide`. Lets an app cross the breakpoint without remounting its content. | low | accept the remount |

What does not need to change: token names and fallbacks, breakpoint, header height, sidebar width, popover z-order, labels (`labelsByLocale` en, ru, uk), the `apps.json` request, ARIA patterns.

## 12. Later items

- **Phone redesign (owner decision 2026-12-02, not designed now).** Phones keep the bottom tab bar and have no header, no switcher, no drawer, and therefore no way to reach other portal apps or the profile menu from the app (Sign out stays in Settings). A later pass decides how phones reach them. Candidates, for that pass only: an "Other apps" row in Settings fed by the same `GET /portal`; a slim header with the profile menu only (portal open question 2); an iPhone-landscape rule. Constraint for that pass: two taps to any list, no height cost in portrait. Nothing in this phase may make it harder: `appsUrl` and the labels are app-wide data, and the widgets components (`AppSwitcher`, `ProfileMenu`) are exported on their own.
- Toast stacking with the update toast and a future banner: not a shell concern.

## 13. Changes to existing design docs (done in this task)

- `desktop.md`: header note; section 2 (sidebar rendered by the widgets; Media and Reminders rows are disclosure buttons that no longer navigate); section 10 (neutral Sign in, brand strip, note without the GitHub sentence); section 13 question 5 retired.
- `INTERACTIONS.md`: navigation, sign-out and header paragraphs.
- `README.md`: this file and the prototype.

## 14. Notes for F3 (frontend-dev) and F4 (ux-reviewer)

F3 build list, in order: (1) `index.css`: layer order, widgets import, `.rwx-shell`, `--sidebar-w` glue; `--accent-soft` value; move the pointer-focus rule to `components`. (2) `features/shell/AppShell.tsx`: split the current component into `Panes` (column ref, tab panes), the phone layout (existing, untouched) and a wide branch with the widgets `AppShell` (`className="rwx-shell"`, `appName="RWX"`, `logo`, `nav` per section 3, `activeNavId`, `onNavigate`, `user={{name: me.displayName, avatarUrl: me.avatarUrl}}`, `onLogout`, `appsUrl` from `/portal` only when non-null, `appsFallback`, `currentAppId="rwx"`, `labels` from `labelsByLocale[locale]`); delete the `Sidebar` function but keep `DecorativeSidebar` (rewritten as the static picture, plus the brand strip). (3) the hash tolerance of section 7. (4) Toast bottom inset. Vitest: mapping of tab and segment to `activeNavId`, `aria-current` on the leaf only, `href` present and default prevented, switcher absent while `appsUrl` is null, no widgets element below `md`, one `main` landmark at both widths, region restore after a breakpoint crossing, skip-link fragment ignored by the router.

F4 checklist: 360, 390, 768, 1024, 1280 in en, ru, uk, light and dark; the focus-ring test of section 5; sticky table header flush under the header at 768 and 1280; popover placement at 768; iPhone landscape; keyboard walk (skip link, header, sidebar, region); VoiceOver reading of the groups (disclosure buttons) and of the current leaf; sign-in and sign-out round trips; contrast of the current leaf after the token change.

## 15. Open questions for the owner (defaults stand unless vetoed)

1. Media and Reminders rows stop navigating (disclosure only). Default: accept (the leaves are always visible once ask 2 lands).
2. Decorative brand strip on the signed-out wide screen (section 8). Default: yes; the alternative is the spec as written (sidebar only, 56px vertical jump).
3. `--accent-soft` light `#fff1e6` for AA (section 5). Default: yes, because the current value fails already in RWX's own UI.
4. The phone frame is not touched, and `hideChrome` is not used (decision 2). Default: as written.

## Verification status

`prototypes/shell-portal.html` and the contrast figures were produced without a browser or a script runner in this session: the contrast ratios were computed by hand from the `theme.css` hex values (WCAG relative luminance), and the prototype was checked by reading only. It has not been rendered at 390, 768 or 1280 px. Whoever opens it first (F3 or F4) should confirm: at 390 no header, no sidebar and a bottom tab bar; at 768 the header, sidebar and a scrolling region with the table header flush under the header; `?model=page` shows the widgets' default behaviour for comparison.
