export function getChartColors(style: CSSStyleDeclaration) {
  return {
    ink: style.getPropertyValue('--ink').trim() || '#1d1d1f',
    muted: style.getPropertyValue('--muted').trim() || '#86868b',
    line: style.getPropertyValue('--line').trim() || '#dedee2',
    surface: style.getPropertyValue('--surface').trim() || '#ffffff',
  }
}
