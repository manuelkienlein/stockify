import { createApiClient } from '~/shared/api/http'

export function useNotificationCount() {
  const { user } = useAuth()
  const api = createApiClient(useApiBase(), 8000)
  const count = useState<number | null>('notification-count', () => null)
  const revision = useState('notification-count-revision', () => 0)

  async function refreshCount(reset = false) {
    const current = ++revision.value
    if (reset) count.value = null
    if (!user.value) return
    const owner = user.value.id
    try {
      const result = await api('getUnreadNotificationCount', {})
      if (current === revision.value && owner === user.value?.id) count.value = result
    } catch {
      // The layout checks session health separately. Keep the last known count on a transient error.
    }
  }

  return { unread: readonly(count), refreshCount }
}
