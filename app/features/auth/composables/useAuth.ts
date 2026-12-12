import type { User as AuthUser } from '../../../shared/api/generated/stockify'
import { createApiClient } from '../../../shared/api/http.ts'
export type { AuthUser }

type SessionStatus = 'unknown' | 'authenticated' | 'anonymous' | 'unavailable'

const sessionChecks = new WeakMap<object, Promise<AuthUser | null>>()

export function authErrorStatus(error: unknown) {
  const status = error as { statusCode?: number; response?: { status?: number } } | undefined
  return status?.statusCode ?? status?.response?.status
}

export function useAuth() {
  const app = useNuxtApp()
  const baseURL = useApiBase()
  const user = useState<AuthUser | null>('authenticated-stockify-user', () => null)
  const status = useState<SessionStatus>('stockify-session-status', () => 'unknown')
  const generation = useState('stockify-session-generation', () => 0)
  const request = createApiClient(baseURL, 8000)
  const unsafe = { method: 'POST' as const }

  function setSession(next: AuthUser | null) {
    generation.value++
    user.value = next
    status.value = next ? 'authenticated' : 'anonymous'
  }

  function checkSession(force = false): Promise<AuthUser | null> {
    if (!force && (status.value === 'authenticated' || status.value === 'anonymous')) return Promise.resolve(user.value)
    const pending = sessionChecks.get(app)
    if (pending) return pending

    const revision = generation.value
    const check = request<AuthUser>('/api/v1/auth/me')
      .then((current) => {
        if (revision === generation.value) setSession(current)
        return user.value
      })
      .catch((error: unknown) => {
        if (revision === generation.value) {
          if (authErrorStatus(error) === 401) setSession(null)
          else status.value = 'unavailable'
        }
        return user.value
      })
      .finally(() => {
        if (sessionChecks.get(app) === check) sessionChecks.delete(app)
      })
    sessionChecks.set(app, check)
    return check
  }

  async function logIn(email: string, password: string) {
    const current = await request<AuthUser>('/api/v1/auth/login', { ...unsafe, body: { email, password } })
    setSession(current)
  }

  async function register(email: string, password: string) {
    const current = await request<AuthUser>('/api/v1/auth/register', { ...unsafe, body: { email, password } })
    setSession(current)
  }

  async function logOut() {
    await request('/api/v1/auth/logout', unsafe)
    setSession(null)
  }

  return {
    user: readonly(user),
    status: readonly(status),
    checkSession,
    logIn,
    register,
    logOut,
    invalidate: () => setSession(null),
  }
}
