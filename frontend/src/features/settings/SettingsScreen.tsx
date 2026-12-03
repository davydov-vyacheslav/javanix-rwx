import type { ApiClient } from '../../api/client'
import { t, type Locale } from '../../i18n'
import type { Me } from '../identity/useMe'
import { AccountDataSection } from './AccountDataSection'
import { InstallSection } from './InstallSection'
import { useWide } from '../../components/useWide'
import { AboutSection } from './AboutSection'
import { SignOutSection } from './SignOutSection'
import { SourcesSection } from './SourcesSection'
import { RegionSection } from './RegionSection'

/**
 * Settings screen: one screen of grouped sections (Sources, Language and timezone, App when installable, About with the version and the source link, Account data; who is signed in and sign out are in the header on wide screens; phones have no header, so they get a Sign out row at the end). The host (App) provides the scroll container and safe areas.
 */
export function SettingsScreen({
  me,
  api,
  locale,
  deviceZone,
}: {
  me: Me
  api?: ApiClient
  locale: Locale
  deviceZone?: string
}) {
  const wide = useWide()
  return (
    <div className="text-ink px-4 pb-6">
      <h1 className="text-title pt-2 font-bold">{t(locale, 'settings.title')}</h1>
      <SourcesSection api={api} locale={locale} />
      <RegionSection userId={me.id} api={api} locale={locale} deviceZone={deviceZone} />
      <InstallSection locale={locale} />
      <AboutSection locale={locale} />
      <AccountDataSection api={api} locale={locale} />
      {!wide && <SignOutSection api={api} locale={locale} />}
    </div>
  )
}
