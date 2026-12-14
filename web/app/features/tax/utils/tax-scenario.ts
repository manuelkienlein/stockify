export interface TaxScenarioLot {
  date: string
  quantity: number
  unitCost: number
}

export interface TaxScenarioInput {
  quantity: number
  sellPrice: number
  buyPrice: number
  sellFee: number
  buyFee: number
  eligibleGains: number
  rate: number
}

export interface TaxScenarioResult {
  historicalCost: number
  saleProceeds: number
  realized: number
  loss: number
  offset: number
  unusedLoss: number
  taxReduction: number
  repurchaseCost: number
  priceDifference: number
  turnoverFees: number
  turnoverCashFlow: number
  shortTermCashEffect: number
  laterGainDifference: number
}

export type TaxScenario = { error: string; result?: never } | { error?: never; result: TaxScenarioResult }

export function simulateTaxScenario(input: TaxScenarioInput, openLots: readonly TaxScenarioLot[]): TaxScenario {
  const { quantity, sellPrice, buyPrice, sellFee, buyFee, eligibleGains, rate } = input
  if (!Object.values(input).every(Number.isFinite)) return { error: 'Gib für alle Felder gültige Zahlen ein.' }
  if (quantity <= 0 || sellPrice <= 0 || buyPrice <= 0)
    return { error: 'Stückzahl, Verkaufskurs und Rückkaufkurs müssen positiv sein.' }
  if (sellFee < 0 || buyFee < 0 || eligibleGains < 0)
    return { error: 'Gebühren und verrechenbare Gewinne müssen mindestens null sein.' }
  if (rate < 0 || rate > 100) return { error: 'Der angenommene Steuersatz muss zwischen 0 und 100 % liegen.' }

  const lots = openLots.filter((lot) => lot.quantity > 0).sort((a, b) => a.date.localeCompare(b.date))
  if (!lots.length) return { error: 'Zu dieser Aktie liegen keine offenen Kauflose vor.' }
  let remaining = quantity
  let historicalCost = 0
  for (const lot of lots) {
    const used = Math.min(remaining, lot.quantity)
    historicalCost += used * lot.unitCost
    remaining -= used
    if (remaining <= 0) break
  }
  if (remaining > quantity * Number.EPSILON * 8)
    return { error: 'Die Stückzahl darf den offenen Bestand nicht überschreiten.' }

  const saleProceeds = quantity * sellPrice - sellFee
  const realized = saleProceeds - historicalCost
  const loss = Math.max(0, -realized)
  const offset = Math.min(loss, eligibleGains)
  const taxReduction = (offset * rate) / 100
  const repurchaseCost = quantity * buyPrice + buyFee
  const turnoverCashFlow = saleProceeds - repurchaseCost
  const result = {
    historicalCost,
    saleProceeds,
    realized,
    loss,
    offset,
    taxReduction,
    repurchaseCost,
    turnoverCashFlow,
    unusedLoss: loss - offset,
    priceDifference: quantity * (buyPrice - sellPrice),
    turnoverFees: sellFee + buyFee,
    shortTermCashEffect: turnoverCashFlow + taxReduction,
    laterGainDifference: historicalCost - repurchaseCost,
  }
  if (!Object.values(result).every(Number.isFinite)) return { error: 'Die eingegebenen Werte sind zu groß.' }
  return { result }
}
