type ThemeOriginRect = Pick<DOMRect, 'left' | 'top' | 'width' | 'height'>

/** Cover every corner even when the shortcut is partly outside the viewport. */
export function getThemeWaveGeometry(
  rect: ThemeOriginRect,
  viewportWidth: number,
  viewportHeight: number,
) {
  const width = Math.max(1, Number.isFinite(viewportWidth) ? viewportWidth : 1)
  const height = Math.max(1, Number.isFinite(viewportHeight) ? viewportHeight : 1)
  const centreX = rect.left + rect.width / 2
  const centreY = rect.top + rect.height / 2
  const x = Math.min(width, Math.max(0, Number.isFinite(centreX) ? centreX : width / 2))
  const y = Math.min(height, Math.max(0, Number.isFinite(centreY) ? centreY : height / 2))
  // The extra pixels prevent an antialiased sliver of the old theme at the corner.
  const radius = Math.hypot(Math.max(x, width - x), Math.max(y, height - y)) + 2
  return { x, y, radius }
}

export function canAnimateThemeWave(
  supportsSnapshots: boolean,
  supportsWebAnimations: boolean,
  reducedMotion: boolean,
) {
  return supportsSnapshots && supportsWebAnimations && !reducedMotion
}
