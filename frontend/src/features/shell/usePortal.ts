import { useQuery } from '@tanstack/react-query'
import { client as defaultClient, type ApiClient } from '../../api/client'

const STORED = 'rwx.portal.appsUrl'

function stored(): string | undefined {
  try {
    return localStorage.getItem(STORED) ?? undefined
  } catch {
    return undefined
  }
}

function remember(url: string | null) {
  try {
    if (url) localStorage.setItem(STORED, url)
    else localStorage.removeItem(STORED)
  } catch {
    // storage blocked: the switcher just needs the network next time
  }
}

/**
 * Public URL of the portal's `apps.json`; none means no app switcher. The last answer is kept on the device, so the
 * widgets can show their own cached list while `/api/v1/portal` is unreachable (offline, a transient error). Only the
 * widgets shell (wide screens) shows the switcher, so phones do not fetch it.
 */
export function useAppsUrl(wide: boolean, api: ApiClient = defaultClient): string | undefined {
  const { data } = useQuery({
    queryKey: ['portal'],
    enabled: wide,
    queryFn: async () => {
      const { data, response } = await api.GET('/api/v1/portal')
      if (!data) throw new Error(`portal ${response.status}`)
      remember(data.appsUrl ?? null)
      return data
    },
  })
  // an answer (even null: no switcher) wins over the remembered value
  return data ? (data.appsUrl ?? undefined) : stored()
}
