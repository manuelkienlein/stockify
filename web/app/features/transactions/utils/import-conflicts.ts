import type { EntryInput, ImportConflict } from '../../../shared/api/generated/stockify'
import { transactionLabels } from '../../../shared/domain/portfolio-data.ts'
import { apiTypes } from '../api/booking-mapper.ts'

const labels = Object.fromEntries(
  Object.entries(apiTypes).map(([key, value]) => [value, transactionLabels[key as keyof typeof transactionLabels]]),
)
const fields = {
  date: 'Datum',
  timestamp: 'Zeitpunkt',
  type: 'Buchungsart',
  instrumentId: 'Instrument',
  quantity: 'Stück',
  unitPrice: 'Kurs',
  amount: 'Betrag',
  fee: 'Gebühr',
  currency: 'Währung',
  externalReference: 'Referenz',
} satisfies Partial<Record<keyof EntryInput, string>>
function display(row: EntryInput, key: keyof typeof fields) {
  const value = row[key]
  if (value == null) return '–'
  if (key === 'type') return labels[row.type] ?? value
  if (['quantity', 'unitPrice', 'amount', 'fee'].includes(key)) {
    // Keep decimal precision and ignore differences in trailing zeros.
    return value
      .replace(/(\.\d*?)0+$/, '$1')
      .replace(/\.$/, '')
      .replace('.', ',')
  }
  return value
}
export function changedFields({ previous, incoming }: ImportConflict) {
  return (Object.keys(fields) as (keyof typeof fields)[])
    .map((key) => ({
      label: fields[key],
      previous: display(previous, key),
      incoming: display(incoming, key),
    }))
    .filter((field) => field.previous !== field.incoming)
}
