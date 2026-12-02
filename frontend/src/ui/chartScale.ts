/**
 * Escalas de los gráficos del kit (§11): lineal con marcas «redondas» y bandas para
 * categorías. Solo posicionan marcas; los valores que se leen salen de `lib/format.ts`.
 */

export interface LinearScale {
  (value: number): number
  domain: [number, number]
  range: [number, number]
}

export function linearScale(domain: [number, number], range: [number, number]): LinearScale {
  const [d0, d1] = domain
  const [r0, r1] = range
  const span = d1 - d0 || 1
  const scale = ((value: number) => r0 + ((value - d0) / span) * (r1 - r0)) as LinearScale
  scale.domain = domain
  scale.range = range
  return scale
}

function niceStep(rawStep: number): number {
  const exponent = Math.floor(Math.log10(rawStep))
  const fraction = rawStep / 10 ** exponent
  const nice = fraction <= 1 ? 1 : fraction <= 2 ? 2 : fraction <= 2.5 ? 2.5 : fraction <= 5 ? 5 : 10
  return nice * 10 ** exponent
}

/**
 * Marcas «redondas» que cubren `[min, max]`. Con `includeZero` el dominio contiene el
 * cero (barras y áreas parten de cero, §11).
 */
export function niceTicks(min: number, max: number, count = 5, includeZero = false): { ticks: number[]; domain: [number, number] } {
  let lo = includeZero ? Math.min(0, min) : min
  let hi = includeZero ? Math.max(0, max) : max
  if (!Number.isFinite(lo) || !Number.isFinite(hi)) return { ticks: [0, 1], domain: [0, 1] }
  if (lo === hi) {
    if (lo === 0) hi = 1
    else if (lo > 0) lo = includeZero ? 0 : lo * 0.9
    else hi = includeZero ? 0 : hi * 0.9
  }
  const step = niceStep((hi - lo) / Math.max(1, count))
  const start = Math.floor(lo / step) * step
  const end = Math.ceil(hi / step) * step
  const ticks: number[] = []
  for (let v = start; v <= end + step / 2; v += step) ticks.push(Math.abs(v) < step / 1e6 ? 0 : Number(v.toPrecision(12)))
  return { ticks, domain: [start, end] }
}

export interface BandScale {
  (index: number): number
  bandwidth: number
  step: number
}

/** Bandas iguales para `count` categorías en `range`, con `padding` (0–1) entre ellas. */
export function bandScale(count: number, range: [number, number], padding = 0.2): BandScale {
  const [r0, r1] = range
  const step = (r1 - r0) / Math.max(1, count)
  const bandwidth = step * (1 - padding)
  const scale = ((index: number) => r0 + index * step + (step - bandwidth) / 2) as BandScale
  scale.bandwidth = bandwidth
  scale.step = step
  return scale
}

/** Trayecto de una barra con extremo redondeado de `r` px sobre la línea base (§11). */
export function roundedBarPath(x: number, width: number, yValue: number, yZero: number, r: number): string {
  const height = Math.abs(yZero - yValue)
  const radius = Math.min(r, width / 2, height)
  if (height === 0) return ''
  if (yValue <= yZero) {
    // Barra hacia arriba: extremo redondeado arriba.
    return [
      `M${x},${yZero}`,
      `V${yValue + radius}`,
      `Q${x},${yValue} ${x + radius},${yValue}`,
      `H${x + width - radius}`,
      `Q${x + width},${yValue} ${x + width},${yValue + radius}`,
      `V${yZero}`,
      'Z',
    ].join(' ')
  }
  // Barra hacia abajo (negativa): extremo redondeado abajo.
  return [
    `M${x},${yZero}`,
    `V${yValue - radius}`,
    `Q${x},${yValue} ${x + radius},${yValue}`,
    `H${x + width - radius}`,
    `Q${x + width},${yValue} ${x + width},${yValue - radius}`,
    `V${yZero}`,
    'Z',
  ].join(' ')
}
