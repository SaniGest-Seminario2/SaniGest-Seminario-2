const RADIUS = 4

/** Segment: only the top one has the rounded end; the base is always straight. */
export function buildBarPath(x: number, y: number, width: number, height: number, rounded: boolean): string {
  const row = rounded ? Math.min(RADIUS, width / 2, height) : 0
  return `M${x},${y + height}V${y + row}Q${x},${y} ${x + row},${y}H${x + width - row}Q${x + width},${y} ${x + width},${y + row}V${y + height}Z`
}
