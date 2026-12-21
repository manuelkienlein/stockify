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

  function setSession(next: AuthUser | null) {
    if (user.value?.id !== next?.id) clearNuxtState('research-list')
    generation.value++
    user.value = next
    status.value = next ? 'authenticated' : 'anonymous'
  }

  function checkSession(force = false): Promise<AuthUser | null> {
    if (!force && (status.value === 'authenticated' || status.value === 'anonymous')) return Promise.resolve(user.value)
    const pending = sessionChecks.get(app)
    if (pending) return pending

    const revision = generation.value
    const check = request('getCurrentUser', {})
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
    const current = await request('createSession', { body: { email, password } })
    setSession(current)
  }

  async function register(email: string, password: string) {
    const current = await request('createRegistration', { body: { email, password } })
    setSession(current)
  }

  async function selectPortfolio(portfolioId: string, displayCurrency: string | null) {
    const owner = user.value?.id
    if (!owner) return
    try {
      await request('selectPortfolio', { body: { portfolioId, displayCurrency } })
    } catch (error) {
      if (user.value?.id === owner && authErrorStatus(error) === 401) setSession(null)
      throw error
    }
    // A session probe sent before the PUT must not restore the previous portfolio.
    if (user.value?.id === owner) setSession({ ...user.value, portfolioId })
  }

  async function changePassword(currentPassword: string, newPassword: string) {
    const owner = user.value?.id
    await request('changePassword', { body: { currentPassword, newPassword } })
    // Ignore any session check that was sent with the previous cookie.
    if (owner === user.value?.id) generation.value++
  }

  async function logOut() {
    await request('deleteSession', {})
    setSession(null)
  }

  return {
    user: readonly(user),
    status: readonly(status),
    checkSession,
    logIn,
    register,
    selectPortfolio,
    changePassword,
    logOut,
    invalidate: () => setSession(null),
  }
}
