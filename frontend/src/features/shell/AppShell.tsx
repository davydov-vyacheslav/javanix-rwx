import {
  AppHeader,
  AppShell as PortalShell,
  labelsByLocale,
  SideNav,
  useSidebarCollapsed,
  type AppEntry,
  type NavItem,
} from '@davydov-vyacheslav/widgets'
import { useCallback, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import type { ApiClient } from '../../api/client'
import { t, type Locale, type MessageKey } from '../../i18n'
import { format } from '../../i18n/format'
import type { Me } from '../identity/useMe'
import { BellIcon, BookIcon, FilmIcon, GearIcon, ShelfIcon } from '../media/icons'
import { BooksScreen } from '../media/BooksScreen'
import { MoviesScreen } from '../media/MoviesScreen'
import { prefersReducedMotion } from '../media/motion'
import { useExpiredCount, useExpiredCounts } from '../reminders/hooks'
import { useRemindersState } from '../reminders/listState'
import { todayIn } from '../reminders/urgency'
import { useSettings } from '../settings/useSettings'
import { RemindersScreen } from '../reminders/RemindersScreen'
import type { ReminderType } from '../reminders/types'
import { Toast } from '../../components/Toast'
import { useWide } from '../../components/useWide'
import { useLogout } from '../identity/useMe'
import { useAppsUrl } from './usePortal'
import { useServiceWorkerUpdate } from '../../pwa/useServiceWorkerUpdate'
import { SettingsScreen } from '../settings/SettingsScreen'

export type Tab = 'books' | 'movies' | 'reminders' | 'settings'

const RWX_ENTRY: readonly AppEntry[] = [{ id: 'rwx', name: 'RWX', url: `${window.location.origin}/` }]

const TABS: { id: Tab; label: MessageKey; icon: ReactNode }[] = [
  { id: 'books', label: 'nav.books', icon: <BookIcon size={24} /> },
  { id: 'movies', label: 'nav.movies', icon: <FilmIcon size={24} /> },
  { id: 'reminders', label: 'nav.reminders', icon: <BellIcon size={24} /> },
  { id: 'settings', label: 'nav.settings', icon: <GearIcon size={24} /> },
]

/** The bell with the count of expired items on it (nothing at zero); the number is read out through the label. */
function BellWithBadge({ expired, locale }: { expired: number; locale: Locale }) {
  return (
    <span className="relative inline-flex">
      <BellIcon size={24} />
      {expired > 0 && (
        <span
          role="img"
          aria-label={format(t(locale, 'nav.expired'), { n: expired })}
          className="bg-danger text-bg text-chip absolute -top-1 -right-2 flex min-w-[16px] items-center justify-center rounded-full px-1 font-semibold"
        >
          {expired > 99 ? '99+' : expired}
        </span>
      )}
    </span>
  )
}

function parseTab(id: string | null): Tab | undefined {
  return TABS.find((x) => x.id === id)?.id
}

/** Hash path parts without `#/`: `#/reminders/licenses` -> ['reminders', 'licenses']. */
const hashParts = () => window.location.hash.replace(/^#\/?/, '').split('/')

const tabKey = (userId: string) => `rwx.tab.${userId}`

function storedTab(userId: string): Tab | undefined {
  try {
    return parseTab(localStorage.getItem(tabKey(userId)))
  } catch {
    return undefined
  }
}

/**
 * Current tab. The first hash segment (`#/movies`, `#/reminders/licenses`) wins, so the Back gesture and reloads keep it; without one the last
 * active tab of this user on this device is restored; first launch, a missing or corrupt value -> Books.
 */
function useTab(userId: string, segment: ReminderType): [Tab, (tab: Tab) => void] {
  const [launchTab] = useState<Tab>(() => storedTab(userId) ?? 'books')
  const [tab, setTab] = useState<Tab>(() => parseTab(hashParts()[0] ?? null) ?? launchTab)
  useEffect(() => {
    // the only history entry without a hash is the launch one, so an empty hash (Back to it) means the launch tab
    const onHash = () => {
      // a fragment that is not a route (the widgets skip link) scrolls and focuses only
      if (window.location.hash && !window.location.hash.startsWith('#/')) return
      const [first] = hashParts()
      setTab(first ? (parseTab(first) ?? 'books') : launchTab)
    }
    window.addEventListener('hashchange', onHash)
    return () => window.removeEventListener('hashchange', onHash)
  }, [launchTab])
  useEffect(() => {
    try {
      localStorage.setItem(tabKey(userId), tab)
    } catch {
      // storage blocked: the tab just stays in memory
    }
  }, [userId, tab])
  // the Reminders route always carries its segment
  const select = useCallback(
    (next: Tab) => {
      setTab(next)
      window.history.pushState(null, '', next === 'reminders' ? `#/reminders/${segment}` : `#/${next}`)
    },
    [segment],
  )
  return [tab, select]
}

/**
 * Keeps the segment and the hash of the Reminders tab in step: a segment in the hash (deep link, Back) becomes the
 * remembered one; a bare or unknown `#/reminders` is rewritten to the remembered segment.
 */
function useReminderRoute(segment: ReminderType, setSegment: (s: ReminderType) => void) {
  useEffect(() => {
    const adopt = () => {
      const [first, second] = hashParts()
      if (first !== 'reminders') return
      if (second === 'subscriptions' || second === 'licenses') setSegment(second)
      else window.history.replaceState(null, '', `#/reminders/${segment}`)
    }
    adopt()
    window.addEventListener('hashchange', adopt)
    return () => window.removeEventListener('hashchange', adopt)
  }, [segment, setSegment])
}

/**
 * The widgets skip link is `<a href="#...-main">`: followed natively it replaces the route in the URL (`#/books`), and a
 * reload would open the launch tab. Focus the target without touching the URL instead.
 */
function useSkipLink(active: boolean) {
  useEffect(() => {
    if (!active) return
    const onClick = (event: MouseEvent) => {
      const link = event.target instanceof Element ? event.target.closest<HTMLAnchorElement>('a.pw-skip') : null
      if (!link) return
      const main = document.getElementById(link.hash.slice(1))
      if (!main) return
      event.preventDefault()
      if (!main.hasAttribute('tabindex')) main.tabIndex = -1
      main.focus()
      main.scrollIntoView?.({ block: 'start' })
    }
    document.addEventListener('click', onClick)
    return () => document.removeEventListener('click', onClick)
  }, [active])
}

/** One tab's screen: hidden (display none) and inert while inactive, so it is neither focusable nor announced. */
function TabPane({ active, children }: { active: boolean; children: ReactNode }) {
  return (
    <div hidden={!active} inert={!active} aria-hidden={!active || undefined}>
      {children}
    </div>
  )
}

const barButton = (current: boolean) =>
  `text-[10px] min-[375px]:text-tab flex min-h-14 w-full flex-col items-center justify-center gap-0.5 px-1 active:opacity-70 ${current ? 'text-accent font-semibold' : 'text-ink-2'}`

/** The phone bottom tab bar: four tabs, icon above label; phones only. */
function TabBar({
  tab,
  locale,
  expired,
  onTab,
}: {
  tab: Tab
  locale: Locale
  expired: number
  onTab: (tab: Tab) => void
}) {
  return (
    <nav
      aria-label={t(locale, 'nav.label')}
      className="border-separator shrink-0 border-t-[0.5px] bg-[var(--tab-bg)] pr-[env(safe-area-inset-right)] pb-[env(safe-area-inset-bottom)] pl-[env(safe-area-inset-left)] backdrop-blur-xl"
    >
      <ul className="flex">
        {TABS.map((x) => (
          <li key={x.id} className="min-w-0 flex-1">
            <button
              type="button"
              aria-current={x.id === tab ? 'page' : undefined}
              onClick={() => onTab(x.id)}
              className={barButton(x.id === tab)}
            >
              {x.id === 'reminders' ? <BellWithBadge expired={expired} locale={locale} /> : x.icon}
              <span className="max-w-full truncate">{t(locale, x.label)}</span>
            </button>
          </li>
        ))}
      </ul>
    </nav>
  )
}

/** The wide navigation tree. Media and Reminders only expand; the leaves carry the hash routes. */
function navTree(locale: Locale, expired = { subscriptions: 0, licenses: 0 }): NavItem[] {
  const leaf = (id: string, label: MessageKey, href: string, n = 0): NavItem => ({
    id,
    label: t(locale, label),
    href,
    // the widgets show a count pill after the text (nothing at zero) and speak the label
    badge: n,
    badgeLabel: n > 0 ? format(t(locale, 'nav.expired'), { n }) : undefined,
  })
  const total = expired.subscriptions + expired.licenses
  return [
    {
      id: 'media',
      label: t(locale, 'nav.media'),
      icon: <ShelfIcon size={24} />,
      children: [leaf('books', 'nav.books', '#/books'), leaf('movies', 'nav.movies', '#/movies')],
    },
    {
      id: 'reminders',
      label: t(locale, 'nav.reminders'),
      icon: <BellIcon size={24} />,
      // the group only says that something is expired; the counts sit on its sections
      badge: total > 0,
      badgeLabel: total > 0 ? format(t(locale, 'nav.expired'), { n: total }) : undefined,
      children: [
        leaf('subscriptions', 'reminders.subscriptions', '#/reminders/subscriptions', expired.subscriptions),
        leaf('licenses', 'reminders.licenses', '#/reminders/licenses', expired.licenses),
      ],
    },
    { ...leaf('settings', 'nav.settings', '#/settings'), icon: <GearIcon size={24} /> },
  ]
}

const brand = <img src="/icon.svg" alt="" width={28} height={28} className="rounded-[22%]" />

/**
 * Signed-out wide frame as a picture: a header strip and a sidebar with the real components, all groups open,
 * dimmed, inert and hidden from assistive tech, so the panel keeps its left and top edges after sign-in.
 */
export function DecorativeFrame({ locale, children }: { locale: Locale; children: ReactNode }) {
  const nav = navTree(locale)
  return (
    <div className="flex min-h-dvh min-w-0 flex-1 flex-col">
      <div aria-hidden="true" inert className="hidden opacity-40 md:block">
        <AppHeader appName="RWX" logo={brand} />
      </div>
      <div className="flex min-h-0 flex-1">
        <aside aria-hidden="true" inert className="pw-sidebar hidden self-stretch opacity-40 md:block">
          <SideNav items={nav} defaultExpandedIds={['media', 'reminders']} />
        </aside>
        {children}
      </div>
    </div>
  )
}

/**
 * Signed-in shell. Phones: one scroll region (safe-area top) above the bottom tab bar (safe-area bottom). From `md`
 * up the shared widgets shell (header, switcher, profile menu, sidebar) frames the same screens and its `main` is the
 * scroll region. The screens are one subtree rendered in either frame, so a breakpoint crossing remounts them (server
 * data and filters survive). A tab's screen mounts the first time it is opened and then stays mounted (search text,
 * sheets, toasts survive); inactive screens are `hidden` + `inert`, which also hides their fixed FAB, toast and sheets.
 * Browsers drop the scroll offset of a region whose content disappears, so the shell keeps one offset per tab and
 * restores it on switch. Activating the current tab scrolls the region to the top.
 */
export function AppShell({ me, api, locale }: { me: Me; api?: ApiClient; locale: Locale }) {
  const reminders = useRemindersState({ userId: me.id, api })
  const { segment } = reminders.state
  const { setSegment } = reminders
  const [tab, select] = useTab(me.id, segment)
  useReminderRoute(segment, setSegment)
  const wide = useWide()
  const [collapsed, setCollapsed] = useSidebarCollapsed({ storageKey: 'rwx.sidebar' })
  const appsUrl = useAppsUrl(wide, api)
  useSkipLink(wide)
  const logout = useLogout(api)
  const { settings } = useSettings(api)
  const today = todayIn(settings?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone)
  const expired = useExpiredCount(today, api) ?? 0
  const expiredBy = useExpiredCounts(today, api) ?? undefined
  const { updateReady, reload } = useServiceWorkerUpdate()
  const [updateDismissed, setUpdateDismissed] = useState(false)
  // the scroll region is the `main` around the panes: RWX's own on phones, the widgets' on wide screens
  const column = useRef<HTMLDivElement>(null)
  const region = () => column.current?.closest('main') ?? null
  const offsets = useRef<Record<Tab, number>>({ books: 0, movies: 0, reminders: 0, settings: 0 })
  const [visited, setVisited] = useState<readonly Tab[]>([tab])
  // mount on first visit (state adjusted during render, the documented pattern: React re-renders at once)
  if (!visited.includes(tab)) setVisited([...visited, tab])

  // runs before paint and before the browser's clamp-scroll event, so the old tab's offset is not overwritten
  useLayoutEffect(() => {
    const el = region()
    if (!el) return
    el.scrollTop = offsets.current[tab]
    const save = () => {
      offsets.current[tab] = el.scrollTop
    }
    el.addEventListener('scroll', save)
    return () => el.removeEventListener('scroll', save)
  }, [tab, wide])

  function onTab(next: Tab) {
    if (next !== tab) {
      select(next)
      return
    }
    region()?.scrollTo?.({ top: 0, behavior: prefersReducedMotion() ? 'auto' : 'smooth' })
  }

  function onSegment(next: ReminderType) {
    setSegment(next)
    // a view mode of the tab: Back leaves the tab, not the previous segment
    window.history.replaceState(null, '', `#/reminders/${next}`)
  }
  // the sidebar's sub-items work from any tab
  function openSegment(next: ReminderType) {
    if (tab !== 'reminders') onTab('reminders')
    onSegment(next)
  }

  const panes = (
    // the table screens need more width than the phone column; the FAB offset follows --column-w
    <div
      ref={column}
      className={`mx-auto w-full max-w-[var(--column-w)] ${tab === 'settings' ? 'md:[--column-w:56rem]' : 'md:[--column-w:64rem]'}`}
    >
      {visited.includes('books') && (
        <TabPane active={tab === 'books'}>
          <BooksScreen locale={locale} userId={me.id} api={api} />
        </TabPane>
      )}
      {visited.includes('movies') && (
        <TabPane active={tab === 'movies'}>
          <MoviesScreen locale={locale} userId={me.id} api={api} />
        </TabPane>
      )}
      {visited.includes('reminders') && (
        <TabPane active={tab === 'reminders'}>
          <RemindersScreen
            locale={locale}
            api={api}
            state={reminders.state}
            onSegment={onSegment}
            onExpiring={reminders.setExpiring}
          />
        </TabPane>
      )}
      {visited.includes('settings') && (
        <TabPane active={tab === 'settings'}>
          <SettingsScreen me={me} api={api} locale={locale} />
        </TabPane>
      )}
    </div>
  )

  const toasts = (
    <>
      {updateReady && !updateDismissed && (
        <Toast
          tone="info"
          message={t(locale, 'app.update')}
          dismissLabel={t(locale, 'media.toast.dismiss')}
          onDismiss={() => setUpdateDismissed(true)}
          durationMs={15_000}
          action={{ label: t(locale, 'app.update.reload'), onClick: reload }}
        />
      )}
      {logout.isError && (
        <Toast
          message={t(locale, 'settings.signOutFailed')}
          dismissLabel={t(locale, 'media.toast.dismiss')}
          onDismiss={logout.reset}
        />
      )}
    </>
  )

  if (wide) {
    return (
      <PortalShell
        className="rwx-shell"
        appName="RWX"
        logo={brand}
        nav={navTree(locale, expiredBy)}
        activeNavId={tab === 'reminders' ? segment : tab}
        onNavigate={(item, event) => {
          // ctrl, cmd, shift and middle clicks keep the browser's own behaviour (open in a new tab or window)
          if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
          event.preventDefault()
          if (item.id === 'subscriptions' || item.id === 'licenses') openSegment(item.id)
          else onTab(item.id as Tab)
        }}
        sidebarCollapsible
        sidebarCollapsed={collapsed}
        onSidebarCollapsedChange={setCollapsed}
        appsUrl={appsUrl}
        appsFallback={RWX_ENTRY}
        currentAppId="rwx"
        user={{ name: me.displayName, avatarUrl: me.avatarUrl ?? undefined }}
        onLogout={() => logout.mutate()}
        labels={labelsByLocale[locale]}
      >
        {panes}
        {toasts}
      </PortalShell>
    )
  }
  return (
    <div className="bg-bg text-ink flex h-dvh flex-col overflow-hidden">
      <main className="min-h-0 min-w-0 flex-1 overflow-y-auto overscroll-contain pt-[env(safe-area-inset-top)] pr-[env(safe-area-inset-right)] pl-[env(safe-area-inset-left)]">
        {panes}
      </main>
      <TabBar tab={tab} locale={locale} expired={expired} onTab={onTab} />
      {toasts}
    </div>
  )
}
