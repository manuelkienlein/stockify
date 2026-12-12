import type { BookingDecimals, TransactionDraft } from '../../../shared/domain/portfolio-data'
import type { CsvPreview } from '../utils/transaction-csv'
import type { BookingType, EntryInput } from '../../../shared/api/generated/stockify'

export const apiTypes = {
  buy: 'BUY',
  sell: 'SELL',
  dividend: 'DIVIDEND',
  interest: 'INTEREST',
  deposit: 'DEPOSIT',
  withdrawal: 'WITHDRAWAL',
  fee: 'FEE',
  tax: 'TAX',
  taxRefund: 'TAX_REFUND',
  split: 'SPLIT',
} as const satisfies Record<TransactionDraft['type'], BookingType>

export function toEntry(row: TransactionDraft, reference = row.reference, exact?: BookingDecimals) {
  return {
    date: row.date,
    timestamp: row.timestamp,
    type: apiTypes[row.type],
    instrumentId: row.assetId || undefined,
    amount: exact?.amount ?? String(row.amount),
    fee: exact?.fee ?? String(row.fee),
    quantity: exact?.quantity ?? row.quantity?.toString(),
    unitPrice: exact?.unitPrice ?? row.price?.toString(),
    currency: 'EUR',
    externalReference: reference,
    note: row.note,
  } satisfies Partial<EntryInput>
}

function canonicalDecimal(value: string | undefined) {
  if (value === undefined) return ''
  const [whole, fraction = ''] = value.replace(/^[+-]/, '').split('.')
  const integer = whole!.replace(/^0+/, '') || '0'
  const digits = fraction.replace(/0+$/, '')
  const sign = value.startsWith('-') && (integer !== '0' || digits) ? '-' : ''
  return sign + integer + (digits ? '.' + digits : '')
}

async function digest(key: string) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key))
  return Array.from(new Uint8Array(bytes), (byte) => byte.toString(16).padStart(2, '0')).join('')
}

export async function withImportReferences({ rows, exactAmounts, existingEntryIds }: CsvPreview) {
  const counts = new Map<string, number>()
  return Promise.all(
    rows.map(async (row, index) => {
      const exact = exactAmounts?.[index] ?? row.exactAmounts
      const existingEntryId = existingEntryIds?.[index]
      const entry = toEntry(row, row.reference, exact)
      if (row.reference || existingEntryId) return { ...entry, existingEntryId }

      const identity = [row.date, row.timestamp ?? '', row.type, row.assetId ?? '']
      const key = JSON.stringify([
        ...identity,
        ...[entry.quantity, entry.unitPrice, entry.amount, entry.fee].map(canonicalDecimal),
      ])
      const occurrence = (counts.get(key) ?? 0) + 1
      counts.set(key, occurrence)
      // Only the compatibility lookup uses the original (lossy) JS number encoding.
      const oldKey = JSON.stringify([...identity, row.quantity ?? '', row.price ?? '', row.amount, row.fee])
      const [legacy, current] = await Promise.all([digest(oldKey), digest(key)])
      return { ...entry, externalReference: `csv:v2:${legacy}:${current}:${occurrence}` }
    }),
  )
}
