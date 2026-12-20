import type { NotificationType } from '../../../shared/api/generated/stockify'

export const notificationTypes = {
  MESSAGE: { label: 'Nachricht', icon: 'i-lucide-mail', color: 'var(--primary)' },
  SYSTEM: { label: 'Systemhinweis', icon: 'i-lucide-info', color: '#2862ad' },
  PRICE_ALERT: { label: 'Kursalarm', icon: 'i-lucide-chart-no-axes-combined', color: 'var(--positive)' },
  IMPORT: { label: 'Import', icon: 'i-lucide-file-input', color: '#a35b14' },
} satisfies Record<NotificationType, { label: string; icon: string; color: string }>

export function notificationStyle(type: NotificationType) {
  return notificationTypes[type] ?? notificationTypes.MESSAGE
}
