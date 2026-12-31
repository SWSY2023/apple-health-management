export function formatNumber(value: number | null | undefined, maximumFractionDigits = 0) {
  if (value == null || !Number.isFinite(value)) return '—'
  return new Intl.NumberFormat('zh-CN', { maximumFractionDigits }).format(value)
}

export function formatFixedNumber(value: number | null | undefined, digits = 0) {
  if (value == null || !Number.isFinite(value)) return '—'
  return new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits,
  }).format(value)
}

export function formatSignedNumber(value: number | null | undefined, digits = 0) {
  const formatted = formatFixedNumber(value, digits)
  return value != null && Number.isFinite(value) && value > 0 ? `+${formatted}` : formatted
}

export function formatMeasurement(value: number | null | undefined) {
  return formatNumber(value, 2)
}
