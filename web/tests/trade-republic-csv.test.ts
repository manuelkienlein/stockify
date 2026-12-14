import assert from 'node:assert/strict'
import test from 'node:test'
import { exportTransactionCsv, parseTransactionCsv } from '../app/features/transactions/utils/transaction-csv.ts'

const columns = [
  'datetime',
  'date',
  'account_type',
  'category',
  'type',
  'asset_class',
  'name',
  'symbol',
  'shares',
  'price',
  'amount',
  'fee',
  'tax',
  'currency',
  'original_amount',
  'original_currency',
  'fx_rate',
  'description',
  'transaction_id',
  'counterparty_name',
  'counterparty_iban',
  'payment_reference',
  'mcc_code',
] as const

type BrokerRow = Partial<Record<(typeof columns)[number], string>>

function csv(rows: BrokerRow[]) {
  const quote = (value: string) => `"${value.replaceAll('"', '""')}"`
  return (
    '\uFEFF' +
    [columns.map(quote).join(','), ...rows.map((row) => columns.map((key) => quote(row[key] ?? '')).join(','))].join(
      '\r\n',
    )
  )
}

function record(day: string, id: string, fields: BrokerRow): BrokerRow {
  const date = `2026-03-${day}`
  return {
    date,
    datetime: `${date}T12:15:00.123456Z`,
    transaction_id: id,
    account_type: 'DEFAULT',
    currency: 'EUR',
    ...fields,
  }
}

const stock = { asset_class: 'STOCK', name: 'Fiktive Aktie, AG', symbol: 'DE0007164600' }
const deposits = record('01', 'example-transfer', {
  category: 'CASH',
  type: 'TRANSFER_INBOUND',
  amount: '500',
  description: 'SYNTHETISCHER PRIVATTEXT',
  counterparty_name: 'SYNTHETISCHER NAME',
  counterparty_iban: 'SYNTHETISCHE IBAN',
  payment_reference: 'SYNTHETISCHER VERWENDUNGSZWECK',
})
const stockBuy = record('02', 'example-buy', {
  ...stock,
  category: 'TRADING',
  type: 'BUY',
  shares: '2',
  price: '50',
  amount: '-100',
  fee: '-1',
  tax: '-2.50',
})
const stockSell = record('05', 'example-sell', {
  ...stock,
  category: 'TRADING',
  type: 'SELL',
  shares: '-1',
  price: '60',
  amount: '60',
  fee: '-1',
  tax: '-0.50',
})

test('broker export preserves gross amounts, fractional timestamps and independent tax entries', () => {
  const input = csv([
    deposits,
    stockBuy,
    record('03', 'example-dividend', {
      ...stock,
      category: 'CASH',
      type: 'DIVIDEND',
      shares: '2',
      amount: '5.10',
      tax: '-0.75',
      original_amount: '6.12',
      original_currency: 'USD',
      fx_rate: '1.2',
    }),
    record('04', 'example-split', {
      ...stock,
      category: 'CORPORATE_ACTION',
      type: 'SPLIT',
      shares: '18',
      currency: '',
    }),
    stockSell,
    record('06', 'example-interest', { category: 'CASH', type: 'INTEREST_PAYMENT', amount: '2.50', tax: '-0.50' }),
    record('07', 'example-tax-correction', { category: 'CASH', type: 'TAX_OPTIMIZATION', amount: '0', tax: '1.30' }),
    record('08', 'example-withdrawal', { category: 'CASH', type: 'TRANSFER_INSTANT_OUTBOUND', amount: '-40' }),
  ])
  const result = parseTransactionCsv(input, [])
  assert.equal(result.format, 'trade-republic')
  assert.equal(result.sourceRows, 8)
  assert.deepEqual(result.issues, [])
  assert.deepEqual(
    result.rows.map((row) => [row.type, row.amount, row.fee, row.quantity]),
    [
      ['deposit', 500, 0, undefined],
      ['buy', 100, 1, 2],
      ['tax', 2.5, 0, undefined],
      ['dividend', 5.1, 0, undefined],
      ['tax', 0.75, 0, undefined],
      ['split', 0, 0, 18],
      ['sell', 60, 1, 1],
      ['tax', 0.5, 0, undefined],
      ['interest', 2.5, 0, undefined],
      ['tax', 0.5, 0, undefined],
      ['taxRefund', 1.3, 0, undefined],
      ['withdrawal', 40, 0, undefined],
    ],
  )
  assert.equal(result.rows[1]?.timestamp, '2026-03-02T12:15:00.123456Z')
  assert.equal(result.rows[1]?.reference, 'tr:default:example-buy')
  assert.equal(result.sourceLines.length, result.rows.length)
  assert.equal(result.sourceLines[1], 3)
  assert.equal(result.sourceLines[2], result.sourceLines[1])
  assert.equal(result.rows[2]?.reference, 'tr:default:example-buy:tax')
  assert.equal(result.rows[10]?.reference, 'tr:default:example-tax-correction:tax')
  assert.ok(!JSON.stringify(result).includes('SYNTHETISCH'))
  assert.equal(result.assets.length, 1)
  assert.equal(result.assets[0]?.id, 'tr-de0007164600')
  assert.equal(result.assets[0]?.price, 60)
  assert.equal(result.assets[0]?.priceDate, '2026-03-05')
  assert.equal(result.assets[0]?.dailyChangePct, null)
})

test('broker API payload preserves decimal digits beyond JavaScript number precision', () => {
  const parsed = parseTransactionCsv(
    csv([
      {
        ...stockBuy,
        shares: '2.000000000000000041',
        price: '50.000000000000000019',
        tax: '-2.5000',
      },
    ]),
    [],
  )
  assert.deepEqual(parsed.issues, [])
  assert.equal(parsed.rows[0]?.quantity, 2)
  assert.deepEqual(parsed.rows[0]?.exactAmounts, {
    amount: '100',
    fee: '1',
    quantity: '2.000000000000000041',
    unitPrice: '50.000000000000000019',
  })
  assert.deepEqual(parsed.rows[1]?.exactAmounts, { amount: '2.5000', fee: '0' })
})

test('reversed and overlapping exports retain references and normalize instruments separately', () => {
  const fund = record('07', 'example-fund', {
    category: 'TRADING',
    type: 'BUY',
    asset_class: 'FUND',
    symbol: 'IE00BK5BQT80',
    shares: '1',
    price: '120',
    amount: '-120',
    fee: '-1',
  })
  const crypto = record('10', 'example-crypto', {
    category: 'TRADING',
    type: 'BUY',
    asset_class: 'CRYPTO',
    symbol: 'BTC',
    shares: '0.0025',
    price: '60000',
    amount: '-150',
    fee: '-1',
  })
  const original = parseTransactionCsv(csv([stockBuy, stockSell, fund, crypto]), [])
  const newer = parseTransactionCsv(csv([crypto, fund, stockSell, stockBuy]), [])
  assert.deepEqual(newer.issues, [])
  assert.deepEqual(new Set(newer.rows.map((row) => row.reference)), new Set(original.rows.map((row) => row.reference)))
  const catalog = Object.fromEntries(newer.assets.map((asset) => [asset.id, asset]))
  assert.equal(catalog['tr-de0007164600']?.price, 60)
  assert.equal(catalog['tr-ie00bk5bqt80']?.category, 'Fonds')
  assert.equal(catalog['tr-btc']?.category, 'Krypto')
  assert.equal(catalog['tr-btc']?.isin, '')

  const restored = parseTransactionCsv(exportTransactionCsv(newer.rows, newer.assets), newer.assets)
  assert.equal(restored.format, 'generic')
  assert.deepEqual(restored.issues, [])
  assert.deepEqual(JSON.parse(JSON.stringify(restored.rows)), JSON.parse(JSON.stringify(newer.rows)))
})

test('ambiguous and unsupported rows are reported without importing partial entries', () => {
  const errorRows = [
    record('12', 'example-unsupported', { category: 'TRADING', type: 'SOMETHING_ELSE', amount: '-20' }),
    record('13', 'example-missing-identity', { ...stockBuy, transaction_id: '' }),
    record('14', 'example-non-euro', { ...stockSell, currency: 'USD' }),
    record('15', 'example-wrong-sign', { ...stockBuy, amount: '100' }),
    record('16', 'example-invalid-split', {
      ...stock,
      category: 'CORPORATE_ACTION',
      type: 'SPLIT',
      currency: '',
      shares: '0',
    }),
    record('17', 'example-net-amount', { ...stockSell, amount: '58.50' }),
  ]
  const result = parseTransactionCsv(csv([deposits, ...errorRows]), [])
  assert.deepEqual(
    result.issues.map((issue) => issue.line),
    [3, 4, 5, 6, 7, 8],
  )
  assert.deepEqual(
    result.rows.map((row) => row.type),
    ['deposit'],
  )
  assert.deepEqual(result.assets, [])
})

test('one invalid decimal does not invalidate every broker row or leave a detached tax entry', () => {
  const parsed = parseTransactionCsv(csv([deposits, { ...stockBuy, tax: '-0.0000000000000000001' }]), [])
  assert.equal(parsed.rows.length, 1)
  assert.equal(parsed.rows[0]?.type, 'deposit')
  assert.equal(parsed.issues[0]?.line, 3)
})
