import { compareTransactions } from './portfolio-data.ts'
import type { TransactionDraft } from './portfolio-data'

export interface TransactionImportPlan {
  rows: TransactionDraft[]
  duplicates: number
  conflicts: number
}

function decimalKey(exact: string | undefined, approximate: number) {
  const value = exact !== undefined && Number(exact) === approximate
    ? exact : approximate.toLocaleString('en-US', { useGrouping: false, maximumSignificantDigits: 21 })
  const [whole = '', fractional = ''] = value.replace(/^-/, '').split('.')
  const integer = whole.replace(/^0+/, '') || '0'
  const fraction = fractional.replace(/0+$/, '')
  const sign = value.startsWith('-') && (integer !== '0' || fraction) ? '-' : ''
  return fraction ? `${sign}${integer}.${fraction}` : `${sign}${integer}`
}

function financialKey(row: TransactionDraft) {
  return JSON.stringify([
    row.date, row.type, row.assetId ?? '',
    decimalKey(row.exactAmounts?.quantity, row.quantity ?? 0),
    decimalKey(row.exactAmounts?.amount, row.amount),
    decimalKey(row.exactAmounts?.fee, row.fee),
  ])
}

function bookingReference(row: TransactionDraft) {
  return row.reference?.trim() || undefined
}

function referencedBookingMatches(first: TransactionDraft, second: TransactionDraft) {
  return financialKey(first) === financialKey(second)
    && (first.price === undefined) === (second.price === undefined)
    && decimalKey(first.exactAmounts?.unitPrice, first.price ?? 0) === decimalKey(second.exactAmounts?.unitPrice, second.price ?? 0)
    && (!first.timestamp || !second.timestamp || compareTransactions(first, second) === 0)
}

function referenceGroup(reference: string) {
  return reference.startsWith('tr:') ? reference.replace(/:tax$/, '') : reference
}

export function planTransactionImport(existing: readonly TransactionDraft[], incoming: readonly TransactionDraft[]): TransactionImportPlan {
  const knownReferences = new Map<string, TransactionDraft>()
  const knownCounts = new Map<string, number>()
  for (const row of existing) {
    const key = financialKey(row)
    const reference = bookingReference(row)
    if (reference) knownReferences.set(reference, row)
    knownCounts.set(key, (knownCounts.get(key) ?? 0) + 1)
  }

  const conflicted = new Set<string>()
  const seenReferences = new Map(knownReferences)
  for (const row of incoming) {
    const reference = bookingReference(row)
    if (!reference) continue
    const known = seenReferences.get(reference)
    if (known && !referencedBookingMatches(known, row)) conflicted.add(referenceGroup(reference))
    seenReferences.set(reference, row)
  }

  const rows: TransactionDraft[] = []
  const incomingReferences = new Set(knownReferences.keys())
  const incomingCounts = new Map<string, number>()
  let duplicates = 0
  let conflicts = 0

  for (const row of incoming) {
    const reference = bookingReference(row)
    if (reference) {
      if (conflicted.has(referenceGroup(reference))) {
        conflicts++
        continue
      }
      if (incomingReferences.has(reference)) {
        duplicates++
        continue
      }
      incomingReferences.add(reference)
    } else {
      const key = financialKey(row)
      const count = (incomingCounts.get(key) ?? 0) + 1
      incomingCounts.set(key, count)
      if (count <= (knownCounts.get(key) ?? 0)) {
        duplicates++
        continue
      }
    }
    rows.push(row)
  }
  return { rows, duplicates, conflicts }
}
