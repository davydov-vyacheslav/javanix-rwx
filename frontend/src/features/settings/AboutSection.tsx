import { t, type Locale } from '../../i18n'
import { SettingsGroup } from './SettingsGroup'

/** Where the source code lives (public repository). */
export const SOURCE_URL = 'https://github.com/davydov-vyacheslav/javanix-rwx'

/** The product version (build time, from the git tag: the portal's `scripts/ci/version.sh`) and the link to the source code. */
export function AboutSection({ locale }: { locale: Locale }) {
  const version = import.meta.env.VITE_APP_VERSION || 'dev'
  return (
    <SettingsGroup id="settings-about" title={t(locale, 'settings.about')}>
      <div className="flex min-h-12 items-center justify-between gap-3 px-4 py-2">
        <span>{t(locale, 'settings.version')}</span>
        <span className="text-ink-2 break-all">RWX {version}</span>
      </div>
      <div className="border-separator border-t-[0.5px]">
        <a
          href={SOURCE_URL}
          target="_blank"
          rel="noopener noreferrer"
          className="flex min-h-12 items-center justify-between gap-3 px-4 py-2 focus-visible:outline-offset-[-2px] active:opacity-70"
        >
          <span>{t(locale, 'settings.source')}</span>
          <span className="text-accent">GitHub</span>
        </a>
      </div>
    </SettingsGroup>
  )
}
