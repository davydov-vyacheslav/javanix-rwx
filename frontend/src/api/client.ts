import { CSRF_COOKIE, CSRF_HEADER, createCsrfMiddleware, readCookie } from '@davydov-vyacheslav/widgets'
import createClient from 'openapi-fetch'
import type { paths } from './schema'

export interface ApiClientOptions {
  baseUrl?: string
  fetch?: typeof fetch
  /** Reads the CSRF token; defaults to the `XSRF-TOKEN` cookie. */
  csrfToken?: () => string | undefined
  /** Called on any 401 response (in addition to the global signed-out signal). */
  onUnauthorized?: () => void
}

export { CSRF_HEADER }

/** Reads the CSRF cookie (`XSRF-TOKEN`) of a cookie string, by default the page's own. */
export function readCsrfCookie(cookie: string = document.cookie): string | undefined {
  return readCookie(CSRF_COOKIE, cookie)
}

type Listener = () => void
const listeners = new Set<Listener>()
let signedOut = false

/** Global signed-out signal: raised by any 401, cleared on a successful sign-in. */
export const authSignal = {
  isSignedOut: () => signedOut,
  raise() {
    if (signedOut) return
    signedOut = true
    listeners.forEach((l) => l())
  },
  reset() {
    if (!signedOut) return
    signedOut = false
    listeners.forEach((l) => l())
  },
  subscribe(l: Listener) {
    listeners.add(l)
    return () => {
      listeners.delete(l)
    }
  },
}

export function createApiClient(options: ApiClientOptions = {}) {
  const api = createClient<paths>({ baseUrl: options.baseUrl ?? '', fetch: options.fetch })
  // the CSRF header on unsafe requests and the 401 hook come from the widgets package; a 401 also raises the global signal
  api.use(
    createCsrfMiddleware({
      csrfToken: options.csrfToken,
      onUnauthorized: () => {
        options.onUnauthorized?.()
        authSignal.raise()
      },
    }),
  )
  return api
}

export type ApiClient = ReturnType<typeof createApiClient>

export const client: ApiClient = createApiClient()
