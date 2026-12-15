import assert from 'node:assert/strict'
import { test } from 'node:test'
import { parseTransactionCsv, tradeAmount } from '../app/features/transactions/utils/transaction-csv.ts'
import { withImportReferences } from '../app/features/transactions/api/booking-mapper.ts'

const a = { id: 'alpha', name: 'Alpha', symbol: 'ABC', isin: 'DE0000000001' }
const b = { id: 'beta', name: 'Beta', symbol: 'ABC', isin: 'GB0000000002' }
const trade = (label: string, id = '') =>
  'Datum;Typ;Wertpapier;Instrument-ID;Stückzahl;Kurs;Währung\n2026-03-01;buy;' + label + ';' + id + ';0,01005;100;EUR'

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
      ['Datum;Typ;Währung;Betrag', ...amounts.map((v) => '2026-03-01;deposit;EUR;' + v)].join('\n'),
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
  assert.match(x!, /^csv:sha256:[0-9a-f]{64}:1$/)
  assert.deepEqual(await references('1,00'), await references('01.0'))
})

test('CSV hashes match the migration and the ledger precision for equivalent offsets', async () => {
  const csv = parseTransactionCsv(
    [
      'date,currency,type,amount,timestamp',
      '2026-03-01,EUR,deposit,1.000000000000000001,',
      '2026-03-01,EUR,deposit,1.000000000000000002,',
      '2026-03-01,EUR,taxrefund,12.340,2026-03-01T10:00:00.123456789+01:00',
      '2026-03-01,EUR,taxrefund,12.34,2026-03-01T09:00:00.123456Z',
    ].join('\n'),
    [],
  )
  assert.deepEqual(csv.issues, [])
  assert.deepEqual(
    (await withImportReferences(csv)).map((row) => row.externalReference),
    [
      'csv:sha256:801922d04ad04153ffb636d4bd4112fbe12f0d8a3cc61e7b9bc00a2fd8ff6dc9:1',
      'csv:sha256:004dbd20061adcf0cd32af89b4d2afd3f2df735ff7789c2ede1286b479c9ac70:1',
      'csv:sha256:e5ddf3fe125ab80a57b56fd6ceff7d72161bcfbdd9dff9e6545fd50d296d1904:1',
      'csv:sha256:e5ddf3fe125ab80a57b56fd6ceff7d72161bcfbdd9dff9e6545fd50d296d1904:2',
    ],
  )
})
