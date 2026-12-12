export function choices(values: (string | null | undefined)[]) {
  return [...new Set(values.filter((value): value is string => !!value))].sort((a, b) => a.localeCompare(b, 'de'))
}
