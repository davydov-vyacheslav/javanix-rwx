import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { beforeEach, describe, expect, it } from 'vitest'
import { createApiClient } from '../../api/client'
import { json } from '../../test/fixtures'
import { useAppsUrl } from './usePortal'

const wrapper = ({ children }: { children: ReactNode }) => (
  <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
    {children}
  </QueryClientProvider>
)

const apiAnswering = (answer: () => Response) =>
  createApiClient({ baseUrl: 'http://localhost', fetch: () => Promise.resolve(answer()) })

const URL_A = 'https://auth.example.com/apps.json'

beforeEach(() => localStorage.clear())

describe('useAppsUrl', () => {
  it('returns the served URL and remembers it', async () => {
    const { result } = renderHook(
      () =>
        useAppsUrl(
          true,
          apiAnswering(() => json({ appsUrl: URL_A })),
        ),
      { wrapper },
    )
    await waitFor(() => expect(result.current).toBe(URL_A))
    expect(localStorage.getItem('rwx.portal.appsUrl')).toBe(URL_A)
  })

  it('falls back to the remembered URL while the request fails', async () => {
    localStorage.setItem('rwx.portal.appsUrl', URL_A)
    const { result } = renderHook(
      () =>
        useAppsUrl(
          true,
          apiAnswering(() => json({ code: 'x' }, 500)),
        ),
      { wrapper },
    )
    await waitFor(() => expect(result.current).toBe(URL_A))
  })

  it('a served "no switcher" wins over the remembered URL and clears it', async () => {
    localStorage.setItem('rwx.portal.appsUrl', URL_A)
    const { result } = renderHook(
      () =>
        useAppsUrl(
          true,
          apiAnswering(() => json({ appsUrl: null })),
        ),
      { wrapper },
    )
    await waitFor(() => expect(result.current).toBeUndefined())
    expect(localStorage.getItem('rwx.portal.appsUrl')).toBeNull()
  })
})
