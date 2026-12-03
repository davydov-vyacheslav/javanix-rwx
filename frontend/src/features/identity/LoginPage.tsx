import { useEffect, useState, useSyncExternalStore } from 'react'
import { t, type Locale } from '../../i18n'
import { InstallSheet } from '../../pwa/InstallSheet'
import { useInstall } from '../../pwa/install'
import { DecorativeFrame } from '../shell/AppShell'

const START_URL = '/oauth2/authorization/idp'

/** Short viewports (phone landscape) shrink the top gap and the icon so the Sign in button stays above the fold. The splash uses the same frame and icon, so splash to signed-out panel only adds what sits below the icon. */
export const panelClass =
  'pb-safe px-safe flex min-h-dvh min-w-0 flex-1 flex-col items-center justify-start gap-4 pt-[max(20dvh,env(safe-area-inset-top))] [@media(max-height:480px)]:pt-[max(1rem,env(safe-area-inset-top))]'

/**
 * The signed-out panel sits below the decorative header strip from `md`; the splash has no strip, so it adds the
 * strip's height on top and the icon stays where it is when the panel replaces the splash.
 */
export const splashOffset =
  'md:pt-[calc(var(--pw-header-h,3.5rem)+env(safe-area-inset-top)+max(20dvh,env(safe-area-inset-top)))] md:[@media(max-height:480px)]:pt-[calc(var(--pw-header-h,3.5rem)+env(safe-area-inset-top)+max(1rem,env(safe-area-inset-top)))]'

export function AppIcon() {
  return (
    <img
      src="/icon-512.png"
      alt=""
      width={192}
      height={192}
      className="size-40 rounded-[22%] md:size-48 [@media(max-height:480px)]:size-24"
    />
  )
}

const subscribeOnline = (listener: () => void) => {
  window.addEventListener('online', listener)
  window.addEventListener('offline', listener)
  return () => {
    window.removeEventListener('online', listener)
    window.removeEventListener('offline', listener)
  }
}

/**
 * Signed out: the app shell without access. From `md` a decorative header strip and sidebar frame the panel; phones show
 * the panel alone. The location hash is never read or written here, a deep link is simply ignored.
 */
export function LoginPage({ error, locale }: { error?: boolean; locale: Locale }) {
  const online = useSyncExternalStore(subscribeOnline, () => navigator.onLine)
  const { mode, promptInstall } = useInstall()
  const [redirecting, setRedirecting] = useState(false)
  const [steps, setSteps] = useState(false)
  // Back from the identity provider can restore this page from the bfcache with the click state still set
  useEffect(() => {
    const reset = () => setRedirecting(false)
    window.addEventListener('pageshow', reset)
    return () => window.removeEventListener('pageshow', reset)
  }, [])
  const blocked = !online || redirecting

  return (
    <div className="bg-bg text-ink flex min-h-dvh">
      <DecorativeFrame locale={locale}>
        <main className={`${panelClass} md:min-h-0`}>
          <h1 className="sr-only">RWX</h1>
          <AppIcon />
          <p className="text-sheet max-w-sm text-center font-semibold">{t(locale, 'login.required')}</p>
          <div aria-live="assertive" aria-atomic="true" className="w-full max-w-sm">
            {error && (
              <p role="alert" className="text-body text-danger bg-danger-bg rounded-md px-4 py-2 text-center">
                {t(locale, 'login.error')}
              </p>
            )}
          </div>
          {!online && (
            <p
              role="status"
              className="text-body text-warn bg-warn-bg w-full max-w-sm rounded-md px-4 py-2 text-center"
            >
              {t(locale, 'login.offline')}
            </p>
          )}
          <a
            href={START_URL}
            aria-disabled={blocked || undefined}
            onClick={(e) => {
              if (blocked) e.preventDefault()
              else setRedirecting(true)
            }}
            className={`bg-accent text-on-accent text-input inline-flex min-h-12 w-full max-w-sm items-center justify-center gap-2 rounded-md px-6 text-center font-semibold ${blocked ? 'opacity-60' : ''}`}
          >
            {redirecting && (
              <span
                aria-hidden="true"
                className="size-[18px] animate-spin rounded-full border-2 border-current border-t-transparent motion-reduce:animate-none"
              />
            )}
            {t(locale, 'login.signIn')}
          </a>
          <p className="text-foot text-ink-2 max-w-sm text-center">{t(locale, 'login.note')}</p>
          {(mode === 'prompt' || mode === 'ios-steps') && (
            <button
              type="button"
              onClick={() => (mode === 'prompt' ? void promptInstall() : setSteps(true))}
              className="text-accent text-body min-h-11 px-4 active:opacity-70"
            >
              {t(locale, mode === 'prompt' ? 'install.row.prompt' : 'install.row.ios')}
            </button>
          )}
          {steps && <InstallSheet locale={locale} onClose={() => setSteps(false)} />}
        </main>
      </DecorativeFrame>
    </div>
  )
}
