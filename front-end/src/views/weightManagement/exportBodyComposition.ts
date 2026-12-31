import type { BodyComposition } from '@/api/health'

const measurementTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
})

function formatMeasurementTime(timestamp: string | null) {
  if (!timestamp) return ''
  const date = new Date(timestamp)
  return Number.isNaN(date.getTime()) ? '' : measurementTime.format(date)
}

function escapeCsv(value: string | number | null) {
  let text = value == null ? '' : String(value)
  // Guard spreadsheet formulas in text received from the API.
  if (typeof value === 'string' && /^(?:[\t\r\n]|[ \t\r\n]*[=+@-])/.test(text)) {
    text = `'${text}`
  }
  return `"${text.replaceAll('"', '""')}"`
}

export function exportBodyComposition(records: BodyComposition[], from: string, to: string) {
  if (!records.length) return
  const rows = [
    ['日期（上海）', '体重（kg）', '体脂率（%）', '去脂体重（kg）', '测量时间（上海）', '来源'],
    ...records.map((record) => [
      record.date,
      record.bodyWeight,
      record.bodyFatPercentage,
      record.leanBodyMass,
      formatMeasurementTime(record.measuredAt),
      record.source,
    ]),
  ]
  const csv = '\uFEFF' + rows.map((row) => row.map(escapeCsv).join(',')).join('\r\n')
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8;' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `健康记录_${from}_${to}.csv`
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
