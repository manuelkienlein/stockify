import type { TransactionDraft } from '../../../shared/domain/portfolio-data'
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

export function toEntry(row: TransactionDraft, baseCurrency = 'EUR') {
  const exact = row.exactAmounts
  return {
    date: row.date,
    timestamp: row.timestamp,
    type: apiTypes[row.type],
    instrumentId: row.assetId || undefined,
    amount: exact?.amount ?? String(row.amount),
    fee: exact?.fee ?? String(row.fee),
    quantity: exact?.quantity ?? row.quantity?.toString(),
    unitPrice: exact?.unitPrice ?? row.price?.toString(),
    currency: baseCurrency,
    externalReference: row.reference,
    note: row.note,
  } satisfies EntryInput
}

function canonicalDecimal(value: string | undefined) {
  if (value === undefined) return ''
  const [whole, fraction = ''] = value.replace(/^[+-]/, '').split('.')
  const integer = whole!.replace(/^0+/, '') || '0'
  const digits = fraction.replace(/0+$/, '')
  const sign = value.startsWith('-') && (integer !== '0' || digits) ? '-' : ''
  return sign + integer + (digits ? '.' + digits : '')
}

// Match the ledger's UTC timestamp and microsecond precision.
function canonicalTimestamp(value?: string) {
  if (!value) return ''
  const fraction = (value.match(/\.(\d+)/)?.[1] ?? '').padEnd(6, '0').slice(0, 6)
  return new Date(value).toISOString().slice(0, 19) + '.' + fraction + 'Z'
}

async function digest(key: string) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key))
  return Array.from(new Uint8Array(bytes), (byte) => byte.toString(16).padStart(2, '0')).join('')
}

export async function withImportReferences({ rows }: CsvPreview, baseCurrency = 'EUR') {
  const counts = new Map<string, number>()
  return Promise.all(
    rows.map(async (row) => {
      const entry = toEntry(row, baseCurrency)
      if (row.reference || row.existingEntryId) return { ...entry, existingEntryId: row.existingEntryId }

      const identity = [row.date, canonicalTimestamp(row.timestamp), row.type, row.assetId ?? '']
      const key = JSON.stringify([
        ...identity,
        ...[entry.quantity, entry.unitPrice, entry.amount, entry.fee].map(canonicalDecimal),
      ])
      const occurrence = (counts.get(key) ?? 0) + 1
      counts.set(key, occurrence)
      return { ...entry, externalReference: 'csv:sha256:' + (await digest(key)) + ':' + occurrence }
    }),
  )
}
