import assert from 'node:assert/strict'
import { test } from 'node:test'
import { parseTransactionCsv, tradeAmount } from '../app/features/transactions/utils/transaction-csv.ts'
import { withImportReferences } from '../app/features/transactions/api/booking-mapper.ts'

const a = { id: 'alpha', name: 'Alpha', symbol: 'ABC', isin: 'DE0000000001' }
const b = { id: 'beta', name: 'Beta', symbol: 'ABC', isin: 'GB0000000002' }
const trade = (label: string, id = '') =>
  'Datum;Typ;Wertpapier;Instrument-ID;Stückzahl;Kurs\n2026-03-01;buy;' + label + ';' + id + ';0,01005;100'

test('ambiguous symbols never depend on catalogue order, explicit identifiers win', () => {
  for (const catalog of [
    [a, b],
    [b, a],
  ]) {
    const idCollision = [{ ...a, id: 'abc' }, b]
    assert.equal(parseTransactionCsv(trade('abc'), idCollision).rows.length, 0)
    assert.equal(parseTransactionCsv(trade('abc', 'abc'), idCollision).rows[0]?.assetId, 'abc')
    const ambiguous = parseTransactionCsv(trade('ABC'), catalog)
    assert.equal(ambiguous.rows.length, 0)
    assert.match(ambiguous.issues[0]!.message, /Mehrdeutig/)
    assert.equal(parseTransactionCsv(trade('ABC', b.id), catalog).rows[0]?.assetId, b.id)
    assert.equal(parseTransactionCsv(trade(a.isin), catalog).rows[0]?.assetId, a.id)
    assert.equal(parseTransactionCsv(trade(a.isin, b.id), catalog).rows.length, 0)
    assert.equal(parseTransactionCsv(trade('Alpha', 'unknown'), catalog).rows.length, 0)
  }
})

test('manual preview and CSV calculate the same exact half cent', () => {
  assert.equal(tradeAmount('0.01005', '100'), '1.01')
  assert.equal(parseTransactionCsv(trade('ABC'), [a]).rows[0]?.exactAmounts?.amount, '1.01')
  assert.equal(tradeAmount('1', '1.004999999999999999'), '1.00')
})

test('reference generation normalizes decimal spelling, retains 18 digits and numbers repeats by exact value', async () => {
  async function references(...amounts: string[]) {
    const parsed = parseTransactionCsv(
      ['Datum;Typ;Betrag', ...amounts.map((v) => '2026-03-01;deposit;' + v)].join('\n'),
      [],
    )
    assert.deepEqual(parsed.issues, [])
    return (await withImportReferences(parsed)).map((row) => row.externalReference!)
  }
  const first = '1.000000000000000001'
  const second = '1.000000000000000002'
  const [x, y, z] = await references(first, second, first)
  assert.deepEqual(await references(second, first), [y, x])
  assert.notEqual(x, y)
  assert.equal(z, x!.slice(0, -1) + '2')
  assert.equal(x!.split(':')[2], '3c068e1c24e2b1446db93aec6b3ec4c442c579f8a6bb04316b519e78885cca46')
  assert.deepEqual(await references('1,00'), await references('01.0'))
})
