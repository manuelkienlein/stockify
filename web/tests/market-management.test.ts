import assert from 'node:assert/strict'
import test from 'node:test'
import {
  companyCountry,
  priceRequest,
  priceTargets,
  quoteText,
} from '../app/features/catalog/utils/market-management.ts'
import type { RemoteListing } from '../app/shared/api/generated/stockify'

const listings: RemoteListing[] = [
  {
    id: 1,
    currency: 'USD',
    exchange: 'XNAS',
    symbol: 'AAPL',
    feeds: [
      { provider: 'EODHD', providerSymbol: 'AAPL.US', interval: 'DAILY' },
      { provider: 'EODHD', providerSymbol: 'OLD.US', interval: 'DISABLED' },
      { provider: 'EODHD', providerSymbol: '  ', interval: 'DAILY' },
      { provider: 'MANUAL' },
    ],
  },
  {
    id: 2,
    currency: 'EUR',
    exchange: 'XETR',
    symbol: 'APC',
    feeds: [{ provider: 'EODHD', providerSymbol: 'APC.XETRA', interval: 'MANUAL' }],
  },
]

test('single price jobs require an active provider symbol from this instrument', () => {
  const targets = priceTargets(listings)
  assert.deepEqual(targets, [
    { symbol: 'AAPL.US', currency: 'USD', exchange: 'XNAS' },
    { symbol: 'APC.XETRA', currency: 'EUR', exchange: 'XETR' },
  ])
  for (const invalid of ['', 'AAPL', 'OLD.US', 'MSFT.US']) assert.equal(priceRequest(targets, invalid), undefined)
  assert.equal(priceRequest([], 'AAPL.US'), undefined)
  assert.deepEqual(priceRequest(targets, 'APC.XETRA'), { dataset: 'prices', provider: 'eodhd', symbol: 'APC.XETRA' })
})

test('service quotes preserve precision, including small crypto prices', () => {
  const q = {
    close: '1202.5',
    currency: 'EUR',
    exchange: 'XETR',
    source: 'MANUAL',
    date: '2026-01-02',
    updatedAt: '2026-01-03T22:00:00Z',
  }
  assert.equal(quoteText(q), '1.202,50 EUR')
  assert.equal(quoteText({ ...q, close: '0.000000000000000001', currency: 'USD' }), '0,000000000000000001 USD')
})

test('company countries use German names, preserve unknown codes and leave missing values empty', () => {
  assert.equal(companyCountry('US'), 'Vereinigte Staaten')
  assert.equal(companyCountry(' de '), 'Deutschland')
  assert.equal(companyCountry('XX'), 'XX')
  assert.equal(companyCountry(''), undefined)
  assert.equal(companyCountry(), undefined)
})
