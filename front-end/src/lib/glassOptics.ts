/** A convex rounded lens: the centre is undistorted; only the curved rim bends light. */
export function createLensMap(width: number, height: number, cornerRadius: number) {
  if (![width, height, cornerRadius].every(Number.isFinite) || width <= 0 || height <= 0) {
    throw new RangeError('A glass lens needs positive, finite dimensions.')
  }
  const mapWidth = Math.max(1, Math.min(640, Math.ceil(width)))
  const mapHeight = Math.max(1, Math.min(640, Math.ceil(height)))
  const radius = Math.max(1, Math.min(cornerRadius, width / 2, height / 2))
  const rim = Math.min(22, radius * 0.8, Math.min(width, height) * 0.35)
  const scale = Math.min(42, Math.max(14, radius * 1.2))
  const pixels = new Uint8ClampedArray(mapWidth * mapHeight * 4)
  for (let row = 0; row < mapHeight; row++) {
    for (let col = 0; col < mapWidth; col++) {
      const x = ((col + 0.5) / mapWidth - 0.5) * width
      const y = ((row + 0.5) / mapHeight - 0.5) * height
      const qx = Math.abs(x) - (width / 2 - radius)
      const qy = Math.abs(y) - (height / 2 - radius)
      const cx = Math.max(qx, 0)
      const cy = Math.max(qy, 0)
      const length = Math.hypot(cx, cy)
      const distance = radius - (length + Math.min(Math.max(qx, qy), 0))
      let nx = 0
      let ny = 0
      if (length > 0) {
        nx = (cx / length) * Math.sign(x)
        ny = (cy / length) * Math.sign(y)
      } else if (qx > qy) nx = Math.sign(x)
      else ny = Math.sign(y)
      // Snell-like falloff from the steep outer wall to the flat, readable centre.
      const bend = distance >= 0 && distance < rim ? Math.pow(1 - distance / rim, 2.2) : 0
      const index = (row * mapWidth + col) * 4
      pixels[index] = Math.round(128 + nx * bend * 124)
      pixels[index + 1] = Math.round(128 + ny * bend * 124)
      pixels[index + 2] = 128
      pixels[index + 3] = 255
    }
  }
  return { width: mapWidth, height: mapHeight, pixels, scale }
}
