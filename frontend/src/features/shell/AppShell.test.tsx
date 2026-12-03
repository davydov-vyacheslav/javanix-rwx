import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApiClient } from '../../api/client'
import { t } from '../../i18n'
import type { Me } from '../identity/useMe'
import { AppShell } from './AppShell'
import { LOGOUT_URL, json, logoutResponse, stubLocationAssign } from '../../test/fixtures'

const me = { id: 'u1', displayName: 'octo' } as Me

const requests: string[] = []

function mount(locale: 'en' | 'ru' | 'uk' = 'en', appsUrl: string | null = null) {
  const api = createApiClient({
    baseUrl: 'http://localhost',
    fetch: (input) => {
      const url = new Request(input).url
      requests.push(url)
      if (url.endsWith('/api/v1/auth/logout')) return Promise.resolve(logoutResponse())
      return Promise.resolve(json(url.endsWith('/api/v1/portal') ? { appsUrl } : []))
    },
  })
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <AppShell me={me} api={api} locale={locale} />
    </QueryClientProvider>,
  )
}

const tabs = () => within(screen.getByRole('navigation', { name: t('en', 'nav.label') }))

let isWide = false
const mediaListeners = new Set<() => void>()

function stubWide(wide: boolean) {
  isWide = wide
  vi.stubGlobal('matchMedia', (q: string) => ({
    get matches() {
      return isWide && (q.includes('min-width: 768px') || q.includes('80rem'))
    },
    media: q,
    addEventListener: (_: string, l: () => void) => mediaListeners.add(l),
    removeEventListener: (_: string, l: () => void) => mediaListeners.delete(l),
  }))
}

beforeEach(() => {
  requests.length = 0
  localStorage.clear()
  window.history.replaceState(null, '', '/')
})

afterEach(() => {
  mediaListeners.clear()
  vi.unstubAllGlobals()
})

describe('AppShell', () => {
  it('table tabs widen the column to 64rem from md, Settings to 56rem', async () => {
    mount()
    const cap = screen.getByRole('main').firstElementChild as HTMLElement
    expect(cap.className).toContain('md:[--column-w:64rem]')
    fireEvent.click(tabs().getByRole('button', { name: 'Settings' }))
    await screen.findByRole('heading', { name: 'Settings', level: 1 })
    expect(cap.className).toContain('md:[--column-w:56rem]')
    expect(cap.className).not.toContain('64rem')
  })

  it('renders four tabs; Books is current at first', async () => {
    mount()
    const buttons = tabs().getAllByRole('button')
    expect(buttons.map((b) => b.textContent)).toEqual(['Books', 'Movies', 'Reminders', 'Settings'])
    expect(tabs().getByRole('button', { name: 'Books' }).getAttribute('aria-current')).toBe('page')
    expect(buttons.filter((b) => b.hasAttribute('aria-current'))).toHaveLength(1)
    expect(document.querySelector('.pw')).toBeNull()
    await screen.findByRole('heading', { name: 'Books' })
  })

  it('one tap reaches Movies and Settings and moves aria-current', async () => {
    mount()
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    expect(tabs().getByRole('button', { name: 'Movies' }).getAttribute('aria-current')).toBe('page')
    expect(tabs().getByRole('button', { name: 'Books' }).hasAttribute('aria-current')).toBe(false)
    fireEvent.click(tabs().getByRole('button', { name: 'Settings' }))
    expect(await screen.findByRole('heading', { name: 'Settings', level: 1 })).toBeTruthy()
    expect(tabs().getByRole('button', { name: 'Settings' }).getAttribute('aria-current')).toBe('page')
    expect(screen.queryByRole('heading', { name: 'Movies', level: 1 })).toBeNull()
  })

  it('the tab lives in the hash, so a reload or Back keeps it', async () => {
    window.history.replaceState(null, '', '/#/movies')
    mount()
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    fireEvent.click(tabs().getByRole('button', { name: 'Settings' }))
    expect(window.location.hash).toBe('#/settings')
  })

  it('first launch (no hash, nothing stored) opens Books', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    expect(tabs().getByRole('button', { name: 'Books' }).getAttribute('aria-current')).toBe('page')
  })

  it('restores the last active tab of this user when there is no hash', async () => {
    mount()
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    cleanup()
    window.history.replaceState(null, '', '/')
    mount()
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    expect(tabs().getByRole('button', { name: 'Movies' }).getAttribute('aria-current')).toBe('page')
    expect(localStorage.getItem('rwx.tab.u1')).toBe('movies')
  })

  it('Back to the launch entry (empty hash) returns to the restored tab, not Books', async () => {
    localStorage.setItem('rwx.tab.u1', 'movies')
    mount()
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    fireEvent.click(tabs().getByRole('button', { name: 'Settings' }))
    await screen.findByRole('heading', { name: 'Settings', level: 1 })
    window.history.replaceState(null, '', '/')
    fireEvent(window, new HashChangeEvent('hashchange'))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    expect(tabs().getByRole('button', { name: 'Movies' }).getAttribute('aria-current')).toBe('page')
  })

  it('the stored tab is per user', async () => {
    localStorage.setItem('rwx.tab.other', 'movies')
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    expect(tabs().getByRole('button', { name: 'Books' }).getAttribute('aria-current')).toBe('page')
  })

  it('a corrupt stored value opens Books', async () => {
    localStorage.setItem('rwx.tab.u1', 'bogus')
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    expect(tabs().getByRole('button', { name: 'Books' }).getAttribute('aria-current')).toBe('page')
  })

  it('the hash wins over the stored tab', async () => {
    localStorage.setItem('rwx.tab.u1', 'movies')
    window.history.replaceState(null, '', '/#/settings')
    mount()
    expect(await screen.findByRole('heading', { name: 'Settings', level: 1 })).toBeTruthy()
  })

  it('tapping the current tab scrolls the region to the top', () => {
    mount()
    const region = screen.getByRole('main')
    const scrollTo = vi.fn()
    region.scrollTo = scrollTo as unknown as typeof region.scrollTo
    fireEvent.click(tabs().getByRole('button', { name: 'Books' }))
    expect(scrollTo).toHaveBeenCalledWith({ top: 0, behavior: 'smooth' })
  })

  it('tab labels follow the locale', () => {
    mount('uk')
    const bar = within(screen.getByRole('navigation'))
    expect(bar.getAllByRole('button').map((b) => b.textContent)).toEqual([
      'Книги',
      'Фільми',
      'Нагадування',
      'Налаштування',
    ])
  })

  it('the tab bar sits in the safe area (tab target size is a ux-review item: jsdom has no layout)', () => {
    mount()
    const nav = screen.getByRole('navigation')
    expect(nav.className).toContain('pb-[env(safe-area-inset-bottom)]')
  })

  it('mounts a screen on its first visit only: no movies request before the Movies tab is opened', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    expect(requests.some((u) => u.includes('/books'))).toBe(true)
    expect(requests.some((u) => u.includes('/movies'))).toBe(false)
    expect(document.querySelectorAll('section')).toHaveLength(1)
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    expect(requests.some((u) => u.includes('/movies'))).toBe(true)
  })

  it('keeps visited screens mounted: search text survives a trip to Movies and back', async () => {
    mount()
    const search = await screen.findByRole('searchbox', { name: /books/i })
    fireEvent.change(search, { target: { value: 'dune' } })
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    fireEvent.click(tabs().getByRole('button', { name: 'Books' }))
    expect((await screen.findByRole('searchbox', { name: /books/i })) as HTMLInputElement).toBe(search)
    expect((search as HTMLInputElement).value).toBe('dune')
  })

  it('caps the content width once for every tab; the tab bar stays outside the cap', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    const cap = screen.getByRole('main').firstElementChild as HTMLElement
    expect(cap.className).toContain('max-w-[var(--column-w)]')
    expect(cap.className).toContain('mx-auto')
    expect(cap.contains(screen.getByRole('navigation'))).toBe(false)
  })

  it('inactive tabs are hidden, inert and aria-hidden; only the active one is in the accessibility tree', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    const panes = [...screen.getByRole('main', { hidden: true }).firstElementChild!.children] as HTMLElement[]
    expect(panes).toHaveLength(2)
    const books = panes[0]!
    const movies = panes[1]!
    expect(books.hidden).toBe(true)
    expect(books.hasAttribute('inert')).toBe(true)
    expect(books.getAttribute('aria-hidden')).toBe('true')
    expect(movies.hidden).toBe(false)
    expect(movies.hasAttribute('inert')).toBe(false)
    expect(movies.hasAttribute('aria-hidden')).toBe(false)
    expect(screen.queryByRole('heading', { name: 'Books', level: 1 })).toBeNull()
    expect(screen.queryByRole('searchbox', { name: /books/i })).toBeNull()
    expect(screen.getByRole('searchbox', { name: /movies/i })).toBeTruthy()
    // the hidden screen's FAB is not exposed either
    expect(screen.getAllByRole('button', { name: t('en', 'media.add') })).toHaveLength(1)
  })

  it('each tab keeps its own scroll offset', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books' })
    const region = screen.getByRole('main')
    region.scrollTop = 120
    fireEvent.scroll(region)
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    expect(region.scrollTop).toBe(0)
    region.scrollTop = 40
    fireEvent.scroll(region)
    fireEvent.click(tabs().getByRole('button', { name: 'Books' }))
    expect(region.scrollTop).toBe(120)
    fireEvent.click(tabs().getByRole('button', { name: 'Movies' }))
    expect(region.scrollTop).toBe(40)
  })
})

const sidebar = () => within(screen.getByRole('navigation', { name: 'Navigation' }))
const leaf = (name: string) => sidebar().getByRole('link', { name })

describe('AppShell on a wide screen', () => {
  beforeEach(() => stubWide(true))

  it('renders the widgets shell: one main, the sidebar tree and no tab bar', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    expect(screen.getAllByRole('main')).toHaveLength(1)
    expect(document.querySelector('header.pw-header')).not.toBeNull()
    expect(screen.queryByRole('navigation', { name: t('en', 'nav.label') })).toBeNull()
    expect(
      sidebar()
        .getAllByRole('button')
        .map((b) => b.textContent),
    ).toEqual(['Media', 'Reminders'])
    expect(
      sidebar()
        .getAllByRole('link')
        .map((b) => b.textContent),
    ).toEqual(['Books', 'Movies', 'Settings'])
  })

  it('marks only the current leaf and routes by hash without a page load', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    expect(leaf('Books').getAttribute('aria-current')).toBe('page')
    expect(sidebar().getByRole('button', { name: 'Media' }).hasAttribute('aria-current')).toBe(false)
    expect(leaf('Books').getAttribute('href')).toBe('#/books')
    expect(fireEvent.click(leaf('Movies'))).toBe(false) // default prevented
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    expect(window.location.hash).toBe('#/movies')
    expect(leaf('Movies').getAttribute('aria-current')).toBe('page')
    expect(leaf('Books').hasAttribute('aria-current')).toBe(false)
  })

  it('a Reminders leaf opens its segment; the group row only expands', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    fireEvent.click(sidebar().getByRole('button', { name: 'Reminders' }))
    expect(window.location.hash).toBe('')
    expect(sidebar().getByRole('button', { name: 'Reminders' }).getAttribute('aria-expanded')).toBe('true')
    fireEvent.click(leaf('Licenses'))
    expect(window.location.hash).toBe('#/reminders/licenses')
    expect(leaf('Licenses').getAttribute('aria-current')).toBe('page')
    expect(leaf('Licenses').getAttribute('href')).toBe('#/reminders/licenses')
    await screen.findByRole('heading', { name: 'Licenses', level: 1 })
    fireEvent.click(leaf('Subscriptions'))
    expect(window.location.hash).toBe('#/reminders/subscriptions')
  })

  it('a modified click on a leaf keeps the browser default (new tab) and the tab stays', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    expect(fireEvent.click(leaf('Movies'), { ctrlKey: true })).toBe(true) // default not prevented
    expect(fireEvent.click(leaf('Movies'), { metaKey: true })).toBe(true)
    expect(window.location.hash).toBe('')
    expect(leaf('Books').getAttribute('aria-current')).toBe('page')
  })

  it('the skip link focuses main and leaves the route in the URL', async () => {
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    fireEvent.click(leaf('Movies'))
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    const skip = document.querySelector<HTMLAnchorElement>('a.pw-skip')!
    expect(fireEvent.click(skip)).toBe(false) // default prevented: the hash is not rewritten
    expect(window.location.hash).toBe('#/movies')
    expect(document.activeElement).toBe(screen.getByRole('main'))
  })

  it('labels follow the locale', async () => {
    mount('ru')
    await screen.findByRole('heading', { name: 'Книги', level: 1 })
    const nav = within(screen.getByRole('navigation', { name: 'Навигация' }))
    expect(nav.getAllByRole('button').map((b) => b.textContent)).toEqual(['Медиа', 'Напоминания'])
  })

  it('shows the profile menu with the user, and the switcher only with an appsUrl', async () => {
    mount()
    expect(screen.getByRole('button', { name: /octo/ })).toBeTruthy()
    await waitFor(() => expect(requests.some((u) => u.endsWith('/api/v1/portal'))).toBe(true))
    expect(screen.queryByRole('button', { name: 'Apps' })).toBeNull()
    cleanup()
    mount('en', 'http://portal.test/apps.json')
    expect(await screen.findByRole('button', { name: 'Apps' })).toBeTruthy()
  })

  it('Sign out in the profile menu runs the logout flow', async () => {
    mount()
    const assign = stubLocationAssign()
    fireEvent.click(screen.getByRole('button', { name: /octo/ }))
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Sign out' }))
    await waitFor(() => expect(assign).toHaveBeenCalledWith(LOGOUT_URL))
  })

  it('a fragment that is not a route (the skip link) does not change the tab', async () => {
    window.history.replaceState(null, '', '/#/movies')
    mount()
    await screen.findByRole('heading', { name: 'Movies', level: 1 })
    window.history.replaceState(null, '', '/#abc-main')
    fireEvent(window, new HashChangeEvent('hashchange'))
    expect(screen.getByRole('heading', { name: 'Movies', level: 1 })).toBeTruthy()
    expect(leaf('Movies').getAttribute('aria-current')).toBe('page')
  })

  it('crossing the breakpoint keeps the route and restores the offset into the new region', async () => {
    stubWide(false)
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    const phone = screen.getByRole('main')
    phone.scrollTop = 70
    fireEvent.scroll(phone)
    isWide = true
    act(() => mediaListeners.forEach((l) => l()))
    expect(document.querySelector('header.pw-header')).not.toBeNull()
    expect(screen.getAllByRole('main')).toHaveLength(1)
    expect(screen.getByRole('main')).not.toBe(phone)
    expect(screen.getByRole('main').scrollTop).toBe(70)
    expect(leaf('Books').getAttribute('aria-current')).toBe('page')
  })

  it('starts expanded wide, keeps the choice per device and uses it at every width', async () => {
    mount()
    const toggle = () => screen.findByRole('button', { name: /navigation/i })
    expect((await toggle()).getAttribute('aria-expanded')).toBe('true')
    fireEvent.click(await toggle())
    expect(localStorage.getItem('rwx.sidebar')).toBe('rail')
    expect((await toggle()).getAttribute('aria-expanded')).toBe('false')
    fireEvent.click(await toggle())
    expect(localStorage.getItem('rwx.sidebar')).toBe('expanded')
  })
})

describe('update toast', () => {
  it('shows Reload on a waiting worker and calls reload', async () => {
    vi.resetModules()
    const reload = vi.fn()
    vi.doMock('../../pwa/useServiceWorkerUpdate', () => ({
      useServiceWorkerUpdate: () => ({ updateReady: true, reload }),
    }))
    const { AppShell: Shell } = await import('./AppShell')
    render(
      <QueryClientProvider client={new QueryClient()}>
        <Shell
          me={me}
          locale="en"
          api={createApiClient({ baseUrl: 'http://localhost', fetch: () => Promise.resolve(json([])) })}
        />
      </QueryClientProvider>,
    )
    expect(screen.getByText(t('en', 'app.update'))).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: t('en', 'app.update.reload') }))
    expect(reload).toHaveBeenCalledOnce()
    fireEvent.click(screen.getByRole('button', { name: t('en', 'media.toast.dismiss') }))
    expect(screen.queryByText(t('en', 'app.update'))).toBeNull()
    vi.doUnmock('../../pwa/useServiceWorkerUpdate')
  })

  it('shows no toast without a waiting worker', () => {
    mount()
    expect(screen.queryByText(t('en', 'app.update'))).toBeNull()
  })
})

describe('portal request', () => {
  const portalRequests = () => requests.filter((u) => u.endsWith('/api/v1/portal'))

  it('is not made below 768px', async () => {
    stubWide(false)
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    expect(portalRequests()).toHaveLength(0)
  })

  it('is made once from 768px', async () => {
    stubWide(true)
    mount()
    await screen.findByRole('heading', { name: 'Books', level: 1 })
    await waitFor(() => expect(portalRequests()).toHaveLength(1))
  })
})
