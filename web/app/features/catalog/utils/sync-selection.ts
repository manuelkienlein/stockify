type Row = { id: string }

// Use catalog order for both actions so a partial run has a predictable order.
export function selectedInstruments(eligible: readonly Row[], filtered: readonly Row[], selected: ReadonlySet<string>) {
  const visibleIds = new Set(filtered.map((item) => item.id))
  const all = eligible.filter((item) => selected.has(item.id)).map((item) => item.id)
  const visible = all.filter((id) => visibleIds.has(id))
  return { all, visible, visibleIds }
}
