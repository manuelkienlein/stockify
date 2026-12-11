import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { planTransactionImport } from '../app/utils/transaction-import-plan.ts'
import { parseTransactionCsv } from '../app/utils/transaction-csv.ts'

const sample = readFileSync(new URL('./fixtures/trade-republic-synthetic.csv', import.meta.url), 'utf8')
const normalized = parseTransactionCsv(sample, [])

test('a later full export adds only the new entry from the overlap', () => {
  const first = planTransactionImport([], normalized.rows.slice(0, -1))
  const overlap = planTransactionImport(first.rows, normalized.rows.toReversed())
  assert.equal(first.rows.length, 3)
  assert.deepEqual(overlap.rows.map(row => row.type), ['taxRefund'])
  assert.equal(overlap.duplicates, 3)
  assert.equal(overlap.conflicts, 0)
  assert.equal(planTransactionImport([...first.rows, ...overlap.rows], normalized.rows).rows.length, 0)
})

test('corrections with an existing transaction ID are surfaced without importing a related tax leg', () => {
  const buy = normalized.rows[1]!
  const tax = normalized.rows[2]!
  const result = planTransactionImport([buy], [{ ...buy, price: 49.99 }, tax, normalized.rows[0]!])
  assert.equal(result.conflicts, 2)
  assert.deepEqual(result.rows.map(row => row.type), ['deposit'])
})

test('distinct broker references may have identical financial terms', () => {
  const deposit = normalized.rows[0]!
  const upcoming = { ...deposit, reference: 'tr:default:another-deposit' }
  assert.deepEqual(planTransactionImport([deposit], [upcoming]).rows, [upcoming])
})
