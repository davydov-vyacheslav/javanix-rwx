import type { ApiClient } from '../../api/client'
import { t, type Locale } from '../../i18n'
import { useLogout } from '../identity/useMe'

/**
 * Sign out for phones only: from `md` up the header of the portal shell has the profile menu (who is signed in, sign
 * out), but the phone layout has no header, so without this row a phone could not sign out.
 */
export function SignOutSection({ api, locale }: { api?: ApiClient; locale: Locale }) {
  const logout = useLogout(api)
  return (
    <section className="mt-6">
      <div className="bg-surface rounded-card overflow-hidden">
        <button
          type="button"
          disabled={logout.isPending}
          onClick={() => logout.mutate()}
          className="text-ink text-input min-h-12 w-full px-4 py-2 text-center focus-visible:outline-offset-[-2px] active:opacity-70 disabled:opacity-60"
        >
          {t(locale, 'settings.signOut')}
        </button>
        {logout.isError && (
          <p role="alert" className="text-danger bg-danger-bg text-body px-4 py-2">
            {t(locale, 'settings.signOutFailed')}
          </p>
        )}
      </div>
    </section>
  )
}
