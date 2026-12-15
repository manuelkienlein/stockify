import { cashScale } from '../../../shared/utils/format.ts'
import { compareTransactions } from '../../../shared/domain/portfolio-data.ts'
import type { Asset, BookingDecimals, Transaction, TransactionDraft } from '../../../shared/domain/portfolio-data'

type TransactionType = TransactionDraft['type']
type CsvAsset = Pick<Asset, 'id' | 'isin' | 'symbol' | 'name'>

interface CsvRecord {
  line: number
  fields: string[]
}

export interface CsvPreview {
  format: 'generic' | 'trade-republic'
  sourceRows: number
  sourceLines: number[]
  assets: Asset[]
  rows: (TransactionDraft & { exactAmounts: BookingDecimals; existingEntryId?: string })[]
  issues: { line: number; message: string }[]
}

const columns = {
  date: ['datum', 'date', 'zeit', 'timestamp', 'buchungstag', 'ausfuhrungsdatum', 'bookingdate', 'tradedate'],
  type: ['typ', 'type', 'transaktionstyp', 'buchungstyp', 'transaktion', 'transactiontype', 'aktion', 'action'],
  asset: ['wertpapier', 'symbol', 'ticker', 'isin', 'asset', 'instrument', 'security'],
  instrumentId: ['instrumentid', 'assetid'],
  quantity: ['stuck', 'stuckzahl', 'anzahl', 'quantity', 'shares', 'menge'],
  price: ['kurs', 'preis', 'price', 'pricepershare', 'stuckpreis', 'kursjeanteil'],
  amount: ['betrag', 'bruttobetrag', 'amount', 'grossamount', 'volumen'],
  fee: ['gebuhr', 'gebuhren', 'fee', 'fees', 'commission', 'fremdkostenpauschale'],
  currency: ['wahrung', 'currency'],
  note: ['notiz', 'note', 'beschreibung', 'description', 'verwendungszweck'],
  reference: ['referenz', 'reference', 'id', 'transaktionsid', 'transactionid', 'orderid'],
  timestamp: ['zeitstempel', 'timestamp', 'datetime'],
  ledgerId: ['buchungsid', 'ledgerentryid'],
} as const

const types = new Map<string, TransactionType>([
  ['buy', 'buy'],
  ['kauf', 'buy'],
  ['sparplan', 'buy'],
  ['sparplanausfuhrung', 'buy'],
  ['sell', 'sell'],
  ['verkauf', 'sell'],
  ['dividend', 'dividend'],
  ['dividende', 'dividend'],
  ['ausschuttung', 'dividend'],
  ['deposit', 'deposit'],
  ['einzahlung', 'deposit'],
  ['gutschrift', 'deposit'],
  ['withdrawal', 'withdrawal'],
  ['auszahlung', 'withdrawal'],
  ['ausbuchung', 'withdrawal'],
  ['fee', 'fee'],
  ['gebuhr', 'fee'],
  ['gebuhren', 'fee'],
  ['kosten', 'fee'],
  ['tax', 'tax'],
  ['steuer', 'tax'],
  ['steuern', 'tax'],
  ['kapitalertragsteuer', 'tax'],
  ['interest', 'interest'],
  ['zins', 'interest'],
  ['zinsen', 'interest'],
  ['taxrefund', 'taxRefund'],
  ['steuererstattung', 'taxRefund'],
  ['split', 'split'],
  ['aktiensplit', 'split'],
])

function normalized(value: string) {
  return value
    .toLowerCase()
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .replace(/[^a-z0-9]/g, '')
}

function delimiterFor(text: string) {
  const counts = new Map([
    [';', 0],
    [',', 0],
    ['\t', 0],
  ])
  let inQuotes = false
  for (const char of text) {
    if (char === '"') inQuotes = !inQuotes
    if (inQuotes) continue
    if (char === '\r' || char === '\n') break
    const count = counts.get(char)
    if (count !== undefined) counts.set(char, count + 1)
  }
  return [...counts].sort((a, b) => b[1] - a[1])[0]?.[0] ?? ';'
}

function readRecords(text: string, separator: string) {
  const records: CsvRecord[] = []
  let fields: string[] = []
  let field = ''
  let line = 1
  let startLine = 1
  let inQuotes = false
  let afterQuote = false

  function finishRecord() {
    fields.push(field.trim())
    if (fields.some(Boolean)) records.push({ line: startLine, fields })
    fields = []
    field = ''
    afterQuote = false
  }

  for (let index = 0; index < text.length; index += 1) {
    const char = text[index]
    if (inQuotes && char === '"') {
      if (text[index + 1] === '"') {
        field += '"'
        index += 1
      } else {
        inQuotes = false
        afterQuote = true
      }
    } else if (!inQuotes && char === separator) {
      fields.push(field.trim())
      field = ''
      afterQuote = false
    } else if (char === '\r' || char === '\n') {
      if (char === '\r' && text[index + 1] === '\n') index += 1
      if (inQuotes) field += '\n'
      else finishRecord()
      line += 1
      if (!inQuotes) startLine = line
    } else if (inQuotes) {
      field += char
    } else if (char === '"' && !field.trim() && !afterQuote) {
      field = ''
      inQuotes = true
    } else if (afterQuote || char === '"') {
      if (char?.trim()) throw new Error(`Ungültige Anführungszeichen in Zeile ${line}.`)
    } else {
      field += char
    }
  }

  if (inQuotes) throw new Error(`Offene Anführungszeichen in Zeile ${startLine}.`)
  finishRecord()
  return records
}

export function transactionDate(value: string) {
  const trimmed = value.trim()
  const iso = /^(\d{4})-(\d{2})-(\d{2})(?:[T ][\d:.+\-Z]+)?$/i.exec(trimmed)
  const german = /^(\d{1,2})\.(\d{1,2})\.(\d{4})$/.exec(trimmed)
  const formatted = iso
    ? `${iso[1]}-${iso[2]}-${iso[3]}`
    : german && `${german[3]}-${german[2]?.padStart(2, '0')}-${german[1]?.padStart(2, '0')}`

  if (!formatted) return undefined
  const year = Number(formatted.slice(0, 4))
  if (year < 1900 || year > 2100) return undefined
  const parsed = new Date(`${formatted}T12:00:00Z`)
  return Number.isFinite(parsed.valueOf()) && parsed.toISOString().slice(0, 10) === formatted ? formatted : undefined
}

export function transactionDecimal(value: string, currency?: string) {
  let cleaned = value.trim().replace('−', '-')
  // Only money fields may carry a single, matching prefix or suffix.
  const unit = cleaned.match(/^([A-Za-z]{3}|€)\s*|\s*([A-Za-z]{3}|€)$/)
  if (unit) {
    const code = (unit[1] ?? unit[2])!.toUpperCase()
    if ((code === '€' ? 'EUR' : code) !== currency) return undefined
    cleaned = cleaned.replace(unit[0], '')
  }
  cleaned = cleaned.replace(/\s/g, '')
  if (cleaned.includes(',') && cleaned.includes('.')) {
    if (!/^[+-]?(?:\d{1,3}(?:\.\d{3})+,\d+|\d{1,3}(?:,\d{3})+\.\d+)$/.test(cleaned)) return undefined
    cleaned =
      cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')
        ? cleaned.replaceAll('.', '').replace(',', '.')
        : cleaned.replaceAll(',', '')
  } else {
    cleaned = cleaned.replace(',', '.')
  }
  if (!/^[+-]?(?:\d+(?:\.\d+)?|\.\d+)$/.test(cleaned)) return undefined
  return cleaned.replace(/^\+/, '')
}

function absoluteDecimal(value?: string) {
  return value?.replace(/^-/, '')
}

function ledgerDecimalFits(value: string | undefined) {
  if (value === undefined) return true
  const [whole = '', fraction = ''] = value.split('.')
  return whole.replace(/^-?0*/, '').length <= 20 && fraction.replace(/0+$/, '').length <= 18
}

export function tradeAmount(quantity: string, price: string, currency = 'EUR') {
  if (![quantity, price].every((value) => ledgerDecimalFits(value) && /^(?:\d+\.?\d*|\.\d+)$/.test(value))) return '0'
  const parts = [quantity, price].map((value) => {
    const [whole = '', fraction = ''] = value.split('.')
    const digits = fraction.replace(/0+$/, '')
    return { coefficient: BigInt((whole + digits).replace(/^0+/, '') || '0'), scale: digits.length }
  })
  const [units, quote] = parts
  const digits = cashScale(currency)
  const factor = 10n ** BigInt(digits)
  const minorUnits = units!.coefficient * quote!.coefficient * factor
  const scale = 10n ** BigInt(units!.scale + quote!.scale)
  const rounded = (minorUnits + scale / 2n) / scale
  if (!digits) return String(rounded)
  return `${rounded / factor}.${String(rounded % factor).padStart(digits, '0')}`
}

const dangerousSpreadsheetText = /^[\s']*[=+\-@\t\r]/

function escapeSpreadsheetText(value: string) {
  return dangerousSpreadsheetText.test(value) ? `'${value}` : value
}

function restoreSpreadsheetText(value: string) {
  return value.startsWith("'") && dangerousSpreadsheetText.test(value.slice(1)) ? value.slice(1) : value
}

export function transactionNumber(value: string, currency?: string) {
  const amount = Number(transactionDecimal(value, currency))
  return Number.isFinite(amount) ? amount : undefined
}

const brokerColumns = [
  'datetime',
  'date',
  'accounttype',
  'category',
  'type',
  'assetclass',
  'name',
  'symbol',
  'shares',
  'price',
  'amount',
  'fee',
  'tax',
  'currency',
  'transactionid',
] as const
type BrokerColumn = (typeof brokerColumns)[number]

const brokerTypes = new Map<string, TransactionType>([
  ['TRADING/BUY', 'buy'],
  ['TRADING/SELL', 'sell'],
  ['CASH/DIVIDEND', 'dividend'],
  ['CASH/INTEREST_PAYMENT', 'interest'],
  ['CASH/TRANSFER_INBOUND', 'deposit'],
  ['CASH/TRANSFER_INSTANT_INBOUND', 'deposit'],
  ['CASH/TRANSFER_OUTBOUND', 'withdrawal'],
  ['CASH/TRANSFER_INSTANT_OUTBOUND', 'withdrawal'],
  ['CORPORATE_ACTION/SPLIT', 'split'],
])

const brokerCategories = new Map<string, Asset['category']>([
  ['STOCK', 'Aktie'],
  ['FUND', 'Fonds'],
  ['CRYPTO', 'Krypto'],
])

function parseTimestamp(value: string) {
  return /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/i.test(value) &&
    Number.isFinite(Date.parse(value))
    ? value
    : undefined
}

function parseTradeRepublicCsv(headings: string[], records: CsvRecord[], baseCurrency: string): CsvPreview {
  const indexes = new Map(headings.map((heading, index) => [heading, index]))
  if (indexes.size !== headings.length || brokerColumns.some((column) => !indexes.has(column))) {
    throw new Error(
      'Der Trade-Republic-Export enthält doppelte oder fehlende Spalten. Verwende den vollständigen Transaktionsexport.',
    )
  }

  const rows: CsvPreview['rows'] = []
  const sourceLines: number[] = []
  const issues: CsvPreview['issues'] = []
  const assets = new Map<string, Asset>()
  const latestPrice = new Map<string, Pick<TransactionDraft, 'date' | 'timestamp'>>()

  for (const record of records) {
    const get = (column: BrokerColumn) => record.fields[indexes.get(column)!] ?? ''
    const fail = (message: string) => issues.push({ line: record.line, message })
    if (record.fields.length !== headings.length) {
      fail('Die Anzahl der Spalten stimmt nicht mit der Kopfzeile überein.')
      continue
    }

    const date = transactionDate(get('date'))
    const timestamp = parseTimestamp(get('datetime'))
    const account = get('accounttype').toLowerCase()
    const brokerId = get('transactionid')
    if (!date || !timestamp || !/^[a-z0-9_-]+$/.test(account) || !/^[a-zA-Z0-9_.-]+$/.test(brokerId)) {
      fail('Buchungsdatum, Zeitstempel, Kontotyp oder Transaktions-ID fehlt oder ist ungültig.')
      continue
    }

    const key = `${get('category').toUpperCase()}/${get('type').toUpperCase()}`
    const taxOnly = key === 'CASH/TAX_OPTIMIZATION'
    const type = brokerTypes.get(key)
    if (!type && !taxOnly) {
      const label = /^[A-Z_]{1,40}\/[A-Z_]{1,40}$/.test(key) ? ` (${key.replace('/', ' / ')})` : ''
      fail(`Dieser Trade-Republic-Buchungstyp wird noch nicht unterstützt${label}.`)
      continue
    }

    const currency = get('currency').toUpperCase()
    if (currency !== baseCurrency && (currency || type !== 'split')) {
      fail(`Erwartet wird ein Buchungsbetrag in ${baseCurrency}.`)
      continue
    }

    const amount = transactionNumber(get('amount') || '0', baseCurrency)
    const fee = transactionNumber(get('fee') || '0', baseCurrency)
    const tax = transactionNumber(get('tax') || '0', baseCurrency)
    if (amount === undefined || fee === undefined || fee > 0 || tax === undefined) {
      fail('Betrag, Gebühr oder Steuerbetrag ist ungültig.')
      continue
    }

    const trade = type === 'buy' || type === 'sell'
    const values = [get('amount'), get('fee'), get('tax')]
    if (trade || type === 'split') values.push(get('shares'))
    if (trade) values.push(get('price'))
    if (values.some((value) => !ledgerDecimalFits(transactionDecimal(value, baseCurrency)))) {
      fail('Ein Buchungswert überschreitet die unterstützte Dezimalgenauigkeit.')
      continue
    }
    if (('tr:' + account + ':' + brokerId).length + (tax ? 4 : 0) > 255) {
      fail('Die Trade-Republic-Referenz ist zu lang.')
      continue
    }
    const quantity = transactionNumber(get('shares'))
    const price = transactionNumber(get('price'), baseCurrency)
    const isOutflow = type === 'buy' || type === 'withdrawal'
    const validValues =
      type === 'split'
        ? amount === 0 && fee === 0 && tax === 0 && !!quantity
        : taxOnly
          ? amount === 0 && fee === 0 && tax !== 0
          : (isOutflow ? amount < 0 : amount > 0) &&
            (!trade ||
              (price !== undefined &&
                price > 0 &&
                quantity !== undefined &&
                (type === 'buy' ? quantity > 0 : quantity < 0)))
    if (!validValues) {
      fail('Vorzeichen, Buchungsbetrag oder Stückzahl passen nicht zum Buchungstyp.')
      continue
    }
    if (
      trade &&
      Math.abs(Math.abs(amount) - Math.abs(quantity!) * price!) > 10 ** -cashScale(baseCurrency) + 0.000001
    ) {
      fail(
        'Handelsbetrag und Kurs × Stückzahl stimmen nicht überein. Erwartet wird der Bruttobetrag vor Gebühren und Steuern.',
      )
      continue
    }

    let assetId: string | undefined
    if (trade || type === 'dividend' || type === 'split') {
      const category = brokerCategories.get(get('assetclass').toUpperCase())
      const symbol = get('symbol').toUpperCase()
      const isCrypto = category === 'Krypto'
      const validSymbol = isCrypto ? /^[A-Z0-9][A-Z0-9.-]{0,15}$/.test(symbol) : /^[A-Z]{2}[A-Z0-9]{9}\d$/.test(symbol)
      if (!category || !validSymbol) {
        fail('Anlageklasse oder Instrumentkennung (ISIN bzw. Kryptosymbol) ist ungültig.')
        continue
      }

      assetId = `tr-${symbol.toLowerCase()}`
      const name = get('name') || symbol
      if (name.length > 200 || /\p{Cc}/u.test(name)) {
        fail('Der Instrumentenname enthält Steuerzeichen oder ist länger als 200 Zeichen.')
        continue
      }
      const asset = assets.get(assetId) ?? {
        id: assetId,
        name,
        symbol,
        isin: isCrypto ? '' : symbol,
        category,
        sector: '–',
        country: '–',
        currency: baseCurrency,
        price: 0,
        dailyChangePct: null,
        color: '#6347eb',
        initials: name.slice(0, 1).toUpperCase(),
        description: 'Instrument aus dem Trade-Republic-Transaktionsexport.',
      }
      const previousQuote = latestPrice.get(assetId)
      const quoteDate = { date, timestamp }
      if (trade && price !== undefined && (!previousQuote || compareTransactions(quoteDate, previousQuote) >= 0)) {
        asset.price = price
        asset.priceDate = date
        latestPrice.set(assetId, quoteDate)
      }
      assets.set(assetId, asset)
    }

    const reference = `tr:${account}:${brokerId}`
    const base = { date, timestamp, assetId, source: 'CSV' as const }
    if (type) {
      const exact = {
        amount: absoluteDecimal(transactionDecimal(get('amount') || '0', baseCurrency))!,
        fee: absoluteDecimal(transactionDecimal(get('fee') || '0', baseCurrency))!,
        quantity:
          type === 'split'
            ? transactionDecimal(get('shares'))
            : trade
              ? absoluteDecimal(transactionDecimal(get('shares')))
              : undefined,
        unitPrice: trade ? transactionDecimal(get('price'), baseCurrency) : undefined,
      }
      sourceLines.push(record.line)
      rows.push({
        ...base,
        type,
        reference,
        amount: Math.abs(amount),
        fee: Math.abs(fee),
        quantity: type === 'split' ? quantity : trade ? Math.abs(quantity!) : undefined,
        price: trade ? price : undefined,
        exactAmounts: exact,
      })
    }
    if (tax) {
      const exact = { amount: absoluteDecimal(transactionDecimal(get('tax'), baseCurrency))!, fee: '0' }
      sourceLines.push(record.line)
      rows.push({
        ...base,
        type: tax > 0 ? 'taxRefund' : 'tax',
        reference: `${reference}:tax`,
        amount: Math.abs(tax),
        fee: 0,
        note: tax > 0 ? 'Steuererstattung laut Trade Republic' : 'Steuerabzug laut Trade Republic',
        exactAmounts: exact,
      })
    }
  }

  return {
    format: 'trade-republic',
    sourceRows: records.length,
    sourceLines,
    assets: [...assets.values()],
    rows,
    issues,
  }
}

export function parseTransactionCsv(text: string, assets: readonly CsvAsset[], baseCurrency = 'EUR'): CsvPreview {
  const cleaned = text.replace(/^\uFEFF/, '').trimStart()
  const separator = delimiterFor(cleaned)
  const [header, ...records] = readRecords(cleaned, separator)
  if (!header || !records.length) throw new Error('Die Datei enthält keine Buchungszeilen.')

  const headings = header.fields.map(normalized)
  if (headings.includes('accounttype') && (headings.includes('assetclass') || headings.includes('datetime'))) {
    return parseTradeRepublicCsv(headings, records, baseCurrency)
  }
  const indexFor = (column: keyof typeof columns) =>
    headings.findIndex((heading) => (columns[column] as readonly string[]).includes(heading))
  if (indexFor('date') === -1 || indexFor('type') === -1) {
    throw new Error('Die Spalten Datum und Typ fehlen im CSV-Import.')
  }

  const rows: CsvPreview['rows'] = []
  const sourceLines: number[] = []
  const issues: CsvPreview['issues'] = []
  const stockifyExport = indexFor('ledgerId') !== -1
  const assetById = new Map(assets.map((asset) => [asset.id, asset]))
  const byIsin = new Map(assets.filter((asset) => asset.isin).map((asset) => [asset.isin.toUpperCase(), asset]))
  // A symbol or name is not a globally unique identifier. Keep collisions visible.
  const aliases = new Map<string, CsvAsset | null>()
  for (const asset of assets) {
    for (const label of [asset.symbol, asset.name, asset.id]) {
      const key = normalized(label)
      if (!key) continue
      const previous = aliases.get(key)
      aliases.set(key, previous === undefined || previous?.id === asset.id ? asset : null)
    }
  }

  for (const record of records) {
    const field = (column: keyof typeof columns) => record.fields[indexFor(column)] ?? ''
    const fail = (message: string) => issues.push({ line: record.line, message })
    const date = transactionDate(field('date'))
    const type = types.get(normalized(field('type')))
    if (record.fields.length !== header.fields.length) {
      fail('Die Anzahl der Spalten stimmt nicht mit der Kopfzeile überein.')
      continue
    }
    if (!date || !type) {
      fail(
        !date
          ? 'Erwartet wird ein Datum zwischen 1900 und 2100 (JJJJ-MM-TT oder TT.MM.JJJJ).'
          : `Unbekannter Buchungstyp „${field('type')}“.`,
      )
      continue
    }

    const currency = field('currency').toUpperCase()
    if ((currency && currency !== baseCurrency) || (!currency && type !== 'split')) {
      fail(`Buchungen für dieses Depot benötigen die Währung ${baseCurrency}.`)
      continue
    }

    const isTrade = type === 'buy' || type === 'sell'
    const assetName = stockifyExport ? restoreSpreadsheetText(field('asset')) : field('asset')
    const instrumentId = field('instrumentId')
    const identified = assetById.get(instrumentId)
    const isinMatch = byIsin.get(assetName.toUpperCase())
    if (instrumentId && (!identified || (isinMatch && identified.id !== isinMatch.id))) {
      fail('Instrument-ID unbekannt oder im Widerspruch zur ISIN. Bitte die Zuordnung prüfen.')
      continue
    }
    const asset = identified ?? isinMatch ?? aliases.get(normalized(assetName))
    if (asset === null) {
      fail('Mehrdeutiges Wertpapier „' + assetName + '“. Bitte ISIN oder Instrument-ID angeben.')
      continue
    }
    if ((isTrade || type === 'dividend' || type === 'split' || assetName || instrumentId) && !asset) {
      fail(
        assetName
          ? `Wertpapier „${assetName}“ fehlt im Instrumentenkatalog. Bitte die Verwaltung, es anzulegen.`
          : 'Wertpapier fehlt.',
      )
      continue
    }

    const quantityInput = transactionDecimal(field('quantity'))
    const quantityText = type === 'split' ? quantityInput : isTrade ? absoluteDecimal(quantityInput) : undefined
    const priceText = isTrade ? transactionDecimal(field('price'), baseCurrency) : undefined
    const feeInput = field('fee')
    const feeText = absoluteDecimal(transactionDecimal(feeInput || '0', baseCurrency))
    const amountInput = field('amount')
    if (![quantityText, priceText, feeText].every(ledgerDecimalFits)) {
      fail('Stückzahl, Kurs oder Gebühr überschreitet die unterstützte Dezimalgenauigkeit.')
      continue
    }

    const quantity = quantityText == null ? undefined : Number(quantityText)
    const price = priceText == null ? undefined : Number(priceText)
    const fee = Number(feeText)
    const amountText = amountInput
      ? absoluteDecimal(transactionDecimal(amountInput, baseCurrency))
      : type === 'split'
        ? '0'
        : isTrade && quantityText && priceText && price! > 0
          ? tradeAmount(quantityText, priceText, baseCurrency)
          : undefined
    const amount = Number(amountText)

    if (
      (isTrade && (!quantity || !price || price <= 0)) ||
      !Number.isFinite(fee) ||
      !Number.isFinite(amount) ||
      (type === 'split' ? amount !== 0 || fee !== 0 || !quantity : amount <= 0)
    ) {
      fail('Betrag, Gebühr oder Handelsdaten ungültig. Käufe und Verkäufe brauchen Stückzahl und Kurs.')
      continue
    }
    if (!ledgerDecimalFits(amountText)) {
      fail('Der Buchungsbetrag überschreitet die unterstützte Dezimalgenauigkeit.')
      continue
    }

    const timezoneInput = field('timestamp')
    const timestamp = parseTimestamp(timezoneInput)
    const existingEntryId = field('ledgerId').toLowerCase()
    const invalidTimestamp = timezoneInput && !timestamp && indexFor('timestamp') !== indexFor('date')
    if (
      invalidTimestamp ||
      (existingEntryId && !/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/.test(existingEntryId))
    ) {
      fail('Zeitstempel oder Buchungs-ID ist ungültig.')
      continue
    }
    const note = stockifyExport ? restoreSpreadsheetText(field('note')) : field('note')
    const reference = stockifyExport ? restoreSpreadsheetText(field('reference')) : field('reference')
    // Multiline notes may contain line feeds and tabs. References must fit on one line.
    if (
      note.length > 500 ||
      /\p{Cc}/u.test(note.replace(/[\t\n]/g, '')) ||
      reference.length > 255 ||
      /\p{Cc}/u.test(reference)
    ) {
      fail('Notiz oder Referenz ist ungültig oder zu lang.')
      continue
    }

    const exact = { amount: amountText!, fee: feeText!, quantity: quantityText, unitPrice: priceText }
    sourceLines.push(record.line)
    rows.push({
      date,
      type,
      assetId: asset?.id,
      quantity,
      price,
      amount,
      fee,
      note: note || undefined,
      reference: reference || undefined,
      timestamp,
      source: 'CSV',
      existingEntryId: existingEntryId || undefined,
      exactAmounts: exact,
    })
  }

  return { format: 'generic', sourceRows: records.length, sourceLines, assets: [], rows, issues }
}

export function exportTransactionCsv(
  rows: readonly (TransactionDraft & Pick<Transaction, 'ledgerId'>)[],
  assets: readonly CsvAsset[],
  baseCurrency = 'EUR',
) {
  const assetById = new Map(assets.map((asset) => [asset.id, asset]))
  const quote = (value: string | number | undefined) => `"${String(value ?? '').replaceAll('"', '""')}"`
  const number = (value: number | undefined, exact?: string) =>
    exact ?? value?.toLocaleString('en-US', { useGrouping: false, maximumSignificantDigits: 21 }) ?? ''
  return (
    '\uFEFF' +
    [
      'date,type,asset,quantity,price,amount,fee,currency,note,reference,timestamp,ledger_entry_id,instrument_id',
      ...rows.map((row) =>
        [
          row.date,
          row.type,
          row.assetId &&
            escapeSpreadsheetText(
              assetById.get(row.assetId)?.isin || assetById.get(row.assetId)?.symbol || row.assetId,
            ),
          number(row.quantity, row.exactAmounts?.quantity),
          number(row.price, row.exactAmounts?.unitPrice),
          number(row.amount, row.exactAmounts?.amount),
          number(row.fee, row.exactAmounts?.fee),
          baseCurrency,
          escapeSpreadsheetText(row.note ?? ''),
          escapeSpreadsheetText(row.reference ?? ''),
          row.timestamp,
          row.ledgerId,
          row.assetId,
        ]
          .map(quote)
          .join(','),
      ),
    ].join('\r\n')
  )
}
