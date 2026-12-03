import { useSyncExternalStore } from 'react'

import { useMutation, useQuery } from '@tanstack/react-query'
import { authSignal, client as defaultClient, type ApiClient } from '../../api/client'
import type { components } from '../../api/schema'

export type Me = components['schemas']['Me']

export const ME_KEY = ['me'] as const

/** True after any API call returned 401. */
export function useSignedOut(): boolean {
  return useSyncExternalStore(authSignal.subscribe, authSignal.isSignedOut)
}

/** Current user; a 401 means signed out (`signedOut`), not an error to retry. */
export function useMe(api: ApiClient = defaultClient) {
  const query = useQuery({
    queryKey: ME_KEY,
    retry: false,
    queryFn: async (): Promise<Me | null> => {
      const { data, response } = await api.GET('/api/v1/me')
      if (response.status === 401) return null
      if (!data) throw new Error(`me ${response.status}`)
      authSignal.reset()
      return data
    },
  })
  return {
    ...query,
    me: query.data ?? undefined,
    signedOut: query.data === null,
  }
}

/** The server builds the end-session URL from its configuration; still, only http(s) or a path of this origin is followed. */
function safeRedirect(url: string): string {
  if (url.startsWith('/') && !url.startsWith('//')) return url
  try {
    const { protocol } = new URL(url)
    if (protocol === 'https:' || protocol === 'http:') return url
  } catch {
    // not a URL
  }
  return '/'
}

export function useLogout(api: ApiClient = defaultClient) {
  return useMutation({
    mutationFn: async () => {
      const { data, response } = await api.POST('/api/v1/auth/logout')
      if (!data) throw new Error(`logout ${response.status}`)
      return safeRedirect(data.redirectUrl)
    },
    // The identity provider's end-session page ends the portal session too, so leave the app: the navigation
    // drops all in-memory state, and nothing is raised or cleared first so the signed-out screen never flashes
    onSuccess: (redirectUrl) => {
      window.location.assign(redirectUrl)
    },
  })
}
