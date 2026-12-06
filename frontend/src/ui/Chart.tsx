/**
 * Primitivas de gráficos (§11) en SVG y React, sin bibliotecas:
 *
 * - `ChartFrame`: `<figure>` con título y conclusión en `<figcaption>`, SVG con
 *   `role="img"` y `aria-labelledby` (sin foco), leyenda y «Ver como tabla» con la tabla
 *   gemela (`<table>` con `<caption>` y `th scope`).
 * - `BarChart` (barras agrupadas desde cero, extremo redondeado de 4 px, 2 px entre
 *   segmentos, textura desde 5 series) y `LineChart` (líneas de 2 px, línea guía,
 *   marcadores y trazo propio desde 5 series, rótulo directo hasta 4, escala fija).
 * - Rejilla hairline, eje, línea de cero `--cj-viz-zero` con rótulo «0», zona bajo cero.
 * - Tooltip por portal que se mantiene con el puntero encima y se cierra con Escape.
 * - Color por entidad (`color`), nunca por posición; texto con tokens de texto.
 */
import { useId, useMemo, useState, type PointerEvent as ReactPointerEvent, type ReactNode } from 'react'
import { Table } from 'lucide-react'
import { Button } from './Button'
import { bandScale, linearScale, niceTicks, roundedBarPath } from './chartScale'
import { cx } from './cx'
import { useElementWidth } from './hooks'
import { useEscapeLayer } from './layers'
import { Portal } from './Portal'
import './Chart.css'

/** Color de serie: posición fija de la paleta categórica o trío saldo/ingreso/egreso. */
export type SeriesColor = 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 'in' | 'out' | 'balance'

export interface ChartPoint {
  /** Número solo para dibujar (`decimalToPlotNumber`); `null` = sin dato. */
  value: number | null
  /** Valor completo ya formateado para el tooltip y la tabla: «$12,000.00». */
  text: string
}

export interface ChartSeries {
  id: string
  label: string
  color: SeriesColor
  points: ReadonlyArray<ChartPoint>
}

export interface ChartCategory {
  key: string
  /** Rótulo del eje: «18 nov». */
  label: string
  /** Rótulo completo del tooltip y la tabla: «Miércoles 18 nov 2026». */
  fullLabel?: string
}

export interface ChartMarker {
  categoryKey: string
  /** «Hoy», «18 nov»: la marca no depende solo del color. */
  label: string
}

/** Propiedades comunes de `BarChart` y `LineChart`. */
export interface ChartBaseProps {
  title: string
  /** Frase con la conclusión: «El saldo proyectado queda bajo cero entre el 18 y el 21 nov 2026.» */
  conclusion: string
  categories: ReadonlyArray<ChartCategory>
  series: ReadonlyArray<ChartSeries>
  /** Rótulo de cada marca del eje Y (formato compacto). El cero se rotula «0». */
  formatTick: (value: number) => string
  /** Encabezado de la primera columna de la tabla gemela: «Fecha». */
  categoryHeader?: string
  height?: number
  /** Nivel del título del gráfico. */
  headingLevel?: 2 | 3
  /** Elegir una categoría con el puntero (equivale a elegirla con teclado en la tabla o la franja). */
  onCategorySelect?: (key: string) => void
  markers?: ReadonlyArray<ChartMarker>
  className?: string
}

const MARGIN = { top: 12, right: 16, bottom: 28, left: 64 }
const PATTERNS = ['diagonal', 'dots', 'cross', 'horizontal', 'vertical', 'reverse', 'grid', 'wave'] as const
const MARKERS = ['circle', 'square', 'triangle', 'diamond', 'cross', 'ring', 'bar', 'star'] as const

function colorClass(color: SeriesColor): string {
  return `cj-chart__series--${color}`
}

/** Fila del tooltip de un gráfico: serie, valor formateado y color de la serie. */
export interface ChartTooltipRow {
  label: string
  text: string
  color: SeriesColor
}

/** Tooltip de un gráfico: posición en la ventana (px), categoría completa y una fila por serie. */
export interface ChartTooltipState {
  x: number
  y: number
  title: string
  rows: Array<ChartTooltipRow>
}

type TooltipState = ChartTooltipState

/** Tooltip de gráfico por portal (§5.16): se cierra con Escape; `null` lo oculta. */
export function ChartTooltip({ state, onClose }: { state: TooltipState | null; onClose: () => void }) {
  useEscapeLayer('tooltip', state !== null, onClose)
  if (!state) return null
  return (
    <Portal>
      <div role="tooltip" className="cj-chart-tooltip" style={{ top: state.y, left: state.x }}>
        <p className="cj-chart-tooltip__title">{state.title}</p>
        <ul className="cj-chart-tooltip__rows">
          {state.rows.map((row) => (
            <li key={row.label} className="cj-chart-tooltip__row">
              <svg className={cx('cj-chart-tooltip__swatch', colorClass(row.color))} viewBox="0 0 10 10" aria-hidden="true" focusable="false">
                <rect width="10" height="10" rx="2" />
              </svg>
              <span>{row.label}</span>
              <span className="cj-chart-tooltip__value">{row.text}</span>
            </li>
          ))}
        </ul>
      </div>
    </Portal>
  )
}

export interface ChartFrameProps {
  title: string
  conclusion: string
  headingLevel?: 2 | 3
  legend?: ReactNode
  /** Tabla gemela. */
  table: { caption: string; columns: string[]; rows: Array<{ key: string; cells: string[] }> }
  children: (ids: { labelledBy: string }) => ReactNode
  className?: string
}

/** Marco accesible de todo gráfico: figura, conclusión, leyenda y tabla gemela. */
export function ChartFrame({ title, conclusion, headingLevel = 3, legend, table, children, className }: ChartFrameProps) {
  const base = useId()
  const titleId = `${base}-titulo`
  const conclusionId = `${base}-conclusion`
  const tableId = `${base}-tabla`
  const [showTable, setShowTable] = useState(false)
  const Heading = headingLevel === 2 ? 'h2' : 'h3'
  return (
    <figure className={cx('cj-chart', className)}>
      <figcaption className="cj-chart__caption">
        <Heading id={titleId} className="cj-chart__title">
          {title}
        </Heading>
        <p id={conclusionId} className="cj-chart__conclusion">
          {conclusion}
        </p>
      </figcaption>
      {legend}
      {children({ labelledBy: `${titleId} ${conclusionId}` })}
      <div className="cj-chart__table-toggle">
        <Button size="sm" variant="ghost" icon={Table} aria-expanded={showTable} aria-controls={tableId} onClick={() => setShowTable((v) => !v)}>
          {showTable ? 'Ocultar tabla' : 'Ver como tabla'}
        </Button>
      </div>
      <div id={tableId} hidden={!showTable} className="cj-chart__table-box">
        <table className="cj-chart__table">
          <caption className="cj-chart__table-caption">{table.caption}</caption>
          <thead>
            <tr>
              {table.columns.map((column, i) => (
                <th key={column} scope="col" className={i > 0 ? 'cj-chart__table-num' : undefined}>
                  {column}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {table.rows.map((row) => (
              <tr key={row.key}>
                {row.cells.map((cell, i) =>
                  i === 0 ? (
                    <th key={i} scope="row">
                      {cell}
                    </th>
                  ) : (
                    <td key={i} className="cj-chart__table-num">
                      {cell}
                    </td>
                  ),
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </figure>
  )
}

/** Leyenda (2 o más series): cada entrada resalta su serie con el puntero o el foco. */
export function ChartLegend({
  series,
  highlighted,
  onHighlight,
  kind,
  patternBase,
}: {
  series: ReadonlyArray<ChartSeries>
  highlighted: string | null
  onHighlight: (id: string | null) => void
  kind: 'bar' | 'line'
  patternBase: string
}) {
  if (series.length < 2) return null
  const coded = series.length >= 5
  return (
    <ul className="cj-chart__legend" aria-label="Leyenda">
      {series.map((s, i) => (
        <li key={s.id}>
          <button
            type="button"
            className="cj-chart__legend-item"
            aria-pressed={highlighted === s.id}
            onPointerEnter={() => onHighlight(s.id)}
            onPointerLeave={() => onHighlight(null)}
            onFocus={() => onHighlight(s.id)}
            onBlur={() => onHighlight(null)}
            onClick={() => onHighlight(highlighted === s.id ? null : s.id)}
          >
            <svg className={cx('cj-chart__swatch', colorClass(s.color))} viewBox="0 0 16 12" aria-hidden="true" focusable="false">
              {kind === 'bar' ? (
                <>
                  <rect width="16" height="12" rx="2" className="cj-chart__mark" />
                  {coded ? <rect width="16" height="12" rx="2" fill={`url(#${patternBase}-${PATTERNS[i % PATTERNS.length]})`} /> : null}
                </>
              ) : (
                <>
                  <line x1="0" y1="6" x2="16" y2="6" className={cx('cj-chart__line', coded && `cj-chart__line--dash-${i % 4}`)} />
                  {coded ? <MarkerShape shape={MARKERS[i % MARKERS.length] ?? 'circle'} x={8} y={6} /> : null}
                </>
              )}
            </svg>
            <span>{s.label}</span>
          </button>
        </li>
      ))}
    </ul>
  )
}

function MarkerShape({ shape, x, y }: { shape: (typeof MARKERS)[number]; x: number; y: number }) {
  const r = 4
  switch (shape) {
    case 'square':
      return <rect x={x - r} y={y - r} width={2 * r} height={2 * r} className="cj-chart__marker" />
    case 'triangle':
      return <path d={`M${x},${y - r} L${x + r},${y + r} L${x - r},${y + r} Z`} className="cj-chart__marker" />
    case 'diamond':
      return <path d={`M${x},${y - r} L${x + r},${y} L${x},${y + r} L${x - r},${y} Z`} className="cj-chart__marker" />
    case 'cross':
      return <path d={`M${x - r},${y - r} L${x + r},${y + r} M${x + r},${y - r} L${x - r},${y + r}`} className="cj-chart__marker cj-chart__marker--stroke" />
    case 'ring':
      return <circle cx={x} cy={y} r={r} className="cj-chart__marker cj-chart__marker--ring" />
    case 'bar':
      return <rect x={x - r} y={y - r / 2} width={2 * r} height={r} className="cj-chart__marker" />
    case 'star':
      return <path d={`M${x},${y - r} L${x + r / 3},${y - r / 3} L${x + r},${y} L${x + r / 3},${y + r / 3} L${x},${y + r} L${x - r / 3},${y + r / 3} L${x - r},${y} L${x - r / 3},${y - r / 3} Z`} className="cj-chart__marker" />
    default:
      return <circle cx={x} cy={y} r={r} className="cj-chart__marker" />
  }
}

/** Texturas para barras desde 5 series (segundo código, §11). */
function PatternDefs({ base }: { base: string }) {
  return (
    <defs>
      <pattern id={`${base}-diagonal`} width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        <line x1="0" y1="0" x2="0" y2="6" className="cj-chart__texture" />
      </pattern>
      <pattern id={`${base}-reverse`} width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(-45)">
        <line x1="0" y1="0" x2="0" y2="6" className="cj-chart__texture" />
      </pattern>
      <pattern id={`${base}-dots`} width="5" height="5" patternUnits="userSpaceOnUse">
        <circle cx="2.5" cy="2.5" r="1.1" className="cj-chart__texture cj-chart__texture--fill" />
      </pattern>
      <pattern id={`${base}-cross`} width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        <path d="M0,3 H6 M3,0 V6" className="cj-chart__texture" />
      </pattern>
      <pattern id={`${base}-horizontal`} width="6" height="5" patternUnits="userSpaceOnUse">
        <line x1="0" y1="2.5" x2="6" y2="2.5" className="cj-chart__texture" />
      </pattern>
      <pattern id={`${base}-vertical`} width="5" height="6" patternUnits="userSpaceOnUse">
        <line x1="2.5" y1="0" x2="2.5" y2="6" className="cj-chart__texture" />
      </pattern>
      <pattern id={`${base}-grid`} width="6" height="6" patternUnits="userSpaceOnUse">
        <path d="M0,0.5 H6 M0.5,0 V6" className="cj-chart__texture" />
      </pattern>
      <pattern id={`${base}-wave`} width="8" height="6" patternUnits="userSpaceOnUse">
        <path d="M0,3 Q2,0 4,3 T8,3" className="cj-chart__texture" />
      </pattern>
    </defs>
  )
}

function useChartGeometry(categories: ReadonlyArray<ChartCategory>, series: ReadonlyArray<ChartSeries>, height: number, includeZero: boolean, fixedDomain?: [number, number]) {
  const [ref, width] = useElementWidth<HTMLDivElement>()
  const values = series.flatMap((s) => s.points.map((p) => p.value)).filter((v): v is number => v !== null)
  const min = fixedDomain ? fixedDomain[0] : Math.min(...values, includeZero ? 0 : Infinity)
  const max = fixedDomain ? fixedDomain[1] : Math.max(...values, includeZero ? 0 : -Infinity)
  const { ticks, domain } = useMemo(() => niceTicks(min, max, 5, includeZero), [min, max, includeZero])
  const innerWidth = Math.max(0, width - MARGIN.left - MARGIN.right)
  const innerHeight = Math.max(0, height - MARGIN.top - MARGIN.bottom)
  const y = linearScale(domain, [MARGIN.top + innerHeight, MARGIN.top])
  const band = bandScale(categories.length, [MARGIN.left, MARGIN.left + innerWidth], 0.25)
  return { ref, width, ticks, domain, y, band, innerWidth, innerHeight }
}

function Axes({ width, height, ticks, y, band, categories, formatTick, domain }: {
  width: number
  height: number
  ticks: number[]
  y: (v: number) => number
  band: ReturnType<typeof bandScale>
  categories: ReadonlyArray<ChartCategory>
  formatTick: (v: number) => string
  domain: [number, number]
}) {
  const hasZero = domain[0] < 0 && domain[1] > 0
  // Rótulos del eje X sin encimarse: uno de cada `every`.
  const every = Math.max(1, Math.ceil(56 / Math.max(1, band.step)))
  return (
    <g aria-hidden="true">
      {hasZero ? <rect x={MARGIN.left} y={y(0)} width={width - MARGIN.left - MARGIN.right} height={Math.max(0, y(domain[0]) - y(0))} className="cj-chart__negative-area" /> : null}
      {ticks.map((t) => (
        <g key={t}>
          <line x1={MARGIN.left} x2={width - MARGIN.right} y1={y(t)} y2={y(t)} className={t === 0 ? 'cj-chart__zero' : 'cj-chart__grid'} />
          <text x={MARGIN.left - 8} y={y(t)} dy="0.32em" textAnchor="end" className="cj-chart__tick">
            {t === 0 ? '0' : formatTick(t)}
          </text>
        </g>
      ))}
      <line x1={MARGIN.left} x2={width - MARGIN.right} y1={height - MARGIN.bottom} y2={height - MARGIN.bottom} className="cj-chart__axis" />
      {categories.map((c, i) =>
        i % every === 0 ? (
          <text key={c.key} x={band(i) + band.bandwidth / 2} y={height - MARGIN.bottom + 18} textAnchor="middle" className="cj-chart__tick">
            {c.label}
          </text>
        ) : null,
      )}
    </g>
  )
}

function MarkerLines({ markers, categories, band, height }: { markers?: ReadonlyArray<ChartMarker>; categories: ReadonlyArray<ChartCategory>; band: ReturnType<typeof bandScale>; height: number }) {
  if (!markers) return null
  return (
    <g aria-hidden="true">
      {markers.map((m) => {
        const i = categories.findIndex((c) => c.key === m.categoryKey)
        if (i < 0) return null
        const x = band(i) + band.bandwidth / 2
        return (
          <g key={m.categoryKey + m.label}>
            <line x1={x} x2={x} y1={MARGIN.top} y2={height - MARGIN.bottom} className="cj-chart__guide" />
            <text x={x + 4} y={MARGIN.top + 10} className="cj-chart__marker-label">
              {m.label}
            </text>
          </g>
        )
      })}
    </g>
  )
}

function tableFor(props: ChartBaseProps) {
  return {
    caption: props.title,
    columns: [props.categoryHeader ?? 'Categoría', ...props.series.map((s) => s.label)],
    rows: props.categories.map((c, i) => ({
      key: c.key,
      cells: [c.fullLabel ?? c.label, ...props.series.map((s) => s.points[i]?.text ?? '—')],
    })),
  }
}

/** Barras agrupadas (magnitud), desde cero. */
export function BarChart(props: ChartBaseProps) {
  const { title, conclusion, categories, series, formatTick, height = 240, headingLevel, onCategorySelect, markers, className } = props
  const patternBase = useId().replace(/[^a-zA-Z0-9_-]/g, '')
  const [highlighted, setHighlighted] = useState<string | null>(null)
  const [tooltip, setTooltip] = useState<TooltipState | null>(null)
  const { ref, width, ticks, domain, y, band } = useChartGeometry(categories, series, height, true)
  const coded = series.length >= 5
  const groupGap = 2
  const barWidth = series.length > 0 ? Math.max(1, (band.bandwidth - groupGap * (series.length - 1)) / series.length) : 0

  function showTooltip(event: ReactPointerEvent, ci: number, si: number) {
    const s = series[si]
    const c = categories[ci]
    if (!s || !c) return
    setTooltip({ x: event.clientX + 12, y: event.clientY + 12, title: c.fullLabel ?? c.label, rows: [{ label: s.label, text: s.points[ci]?.text ?? '—', color: s.color }] })
  }

  return (
    <ChartFrame
      title={title}
      conclusion={conclusion}
      headingLevel={headingLevel}
      className={className}
      table={tableFor(props)}
      legend={<ChartLegend series={series} highlighted={highlighted} onHighlight={setHighlighted} kind="bar" patternBase={patternBase} />}
    >
      {({ labelledBy }) => (
        <div ref={ref} className="cj-chart__plot" onPointerLeave={() => setTooltip(null)}>
          {width > 0 ? (
            <svg className="cj-chart__svg" width={width} height={height} viewBox={`0 0 ${width} ${height}`} role="img" aria-labelledby={labelledBy} focusable="false">
              {coded ? <PatternDefs base={patternBase} /> : null}
              <Axes width={width} height={height} ticks={ticks} y={y} band={band} categories={categories} formatTick={formatTick} domain={domain} />
              {categories.map((c, ci) => (
                <g key={c.key}>
                  {series.map((s, si) => {
                    const v = s.points[ci]?.value
                    if (v === null || v === undefined) return null
                    const x = band(ci) + si * (barWidth + groupGap)
                    const d = roundedBarPath(x, barWidth, y(v), y(0), 4)
                    if (!d) return null
                    return (
                      <g
                        key={s.id}
                        className={cx('cj-chart__bar', colorClass(s.color), highlighted && highlighted !== s.id && 'cj-chart__dimmed')}
                        onPointerMove={(event) => showTooltip(event, ci, si)}
                        onClick={() => onCategorySelect?.(c.key)}
                      >
                        {/* Área sensible mayor que la marca */}
                        <rect x={x - 1} y={MARGIN.top} width={barWidth + 2} height={height - MARGIN.top - MARGIN.bottom} className="cj-chart__hit" />
                        <path d={d} className="cj-chart__mark" />
                        {coded ? <path d={d} fill={`url(#${patternBase}-${PATTERNS[si % PATTERNS.length]})`} /> : null}
                      </g>
                    )
                  })}
                </g>
              ))}
              <MarkerLines markers={markers} categories={categories} band={band} height={height} />
            </svg>
          ) : null}
          <ChartTooltip state={tooltip} onClose={() => setTooltip(null)} />
        </div>
      )}
    </ChartFrame>
  )
}

export interface LineChartProps extends ChartBaseProps {
  /** Escala fija para todo el rango cargado (no se recalcula al filtrar, §11). */
  domain?: [number, number]
  /** Partir de cero (áreas). Una línea de saldo puede no partir de cero. */
  includeZero?: boolean
}

/** Líneas (evolución) con línea guía y tooltip de todas las series. */
export function LineChart(props: LineChartProps) {
  const { title, conclusion, categories, series, formatTick, height = 240, headingLevel, onCategorySelect, markers, domain: fixedDomain, includeZero = false, className } = props
  const patternBase = useId().replace(/[^a-zA-Z0-9_-]/g, '')
  const [highlighted, setHighlighted] = useState<string | null>(null)
  const [hover, setHover] = useState<number | null>(null)
  const [tooltip, setTooltip] = useState<TooltipState | null>(null)
  const { ref, width, ticks, domain, y, band } = useChartGeometry(categories, series, height, includeZero, fixedDomain)
  const coded = series.length >= 5
  const direct = series.length >= 2 && series.length <= 4

  const xAt = (i: number) => band(i) + band.bandwidth / 2

  function onMove(event: ReactPointerEvent<SVGSVGElement>) {
    const rect = event.currentTarget.getBoundingClientRect()
    const px = event.clientX - rect.left
    const i = Math.min(categories.length - 1, Math.max(0, Math.round((px - MARGIN.left - band.step / 2) / Math.max(1, band.step))))
    const c = categories[i]
    if (!c) return
    setHover(i)
    setTooltip({
      x: event.clientX + 12,
      y: event.clientY + 12,
      title: c.fullLabel ?? c.label,
      rows: series.map((s) => ({ label: s.label, text: s.points[i]?.text ?? '—', color: s.color })),
    })
  }

  return (
    <ChartFrame
      title={title}
      conclusion={conclusion}
      headingLevel={headingLevel}
      className={className}
      table={tableFor(props)}
      legend={<ChartLegend series={series} highlighted={highlighted} onHighlight={setHighlighted} kind="line" patternBase={patternBase} />}
    >
      {({ labelledBy }) => (
        <div ref={ref} className="cj-chart__plot">
          {width > 0 ? (
            <svg
              className="cj-chart__svg"
              width={width}
              height={height}
              viewBox={`0 0 ${width} ${height}`}
              role="img"
              aria-labelledby={labelledBy}
              focusable="false"
              onPointerMove={onMove}
              onPointerLeave={() => {
                setHover(null)
                setTooltip(null)
              }}
              onClick={() => {
                const c = hover !== null ? categories[hover] : undefined
                if (c) onCategorySelect?.(c.key)
              }}
            >
              <Axes width={width} height={height} ticks={ticks} y={y} band={band} categories={categories} formatTick={formatTick} domain={domain} />
              {hover !== null ? <line x1={xAt(hover)} x2={xAt(hover)} y1={MARGIN.top} y2={height - MARGIN.bottom} className="cj-chart__guide" aria-hidden="true" /> : null}
              {series.map((s, si) => {
                const pts = s.points
                  .map((p, i) => (p.value === null ? null : ([xAt(i), y(p.value)] as const)))
                const segments: string[] = []
                let current = ''
                pts.forEach((p) => {
                  if (!p) {
                    if (current) segments.push(current)
                    current = ''
                    return
                  }
                  current += `${current ? 'L' : 'M'}${p[0]},${p[1]} `
                })
                if (current) segments.push(current)
                const last = [...pts].reverse().find((p) => p !== null)
                return (
                  <g key={s.id} className={cx(colorClass(s.color), highlighted && highlighted !== s.id && 'cj-chart__dimmed')} aria-hidden="true">
                    {segments.map((d, k) => (
                      <path key={k} d={d} className={cx('cj-chart__line', coded && `cj-chart__line--dash-${si % 4}`)} />
                    ))}
                    {coded
                      ? pts.map((p, i) => (p ? <MarkerShape key={i} shape={MARKERS[si % MARKERS.length] ?? 'circle'} x={p[0]} y={p[1]} /> : null))
                      : hover !== null && pts[hover]
                        ? <circle cx={pts[hover]?.[0]} cy={pts[hover]?.[1]} r={4} className="cj-chart__marker" />
                        : null}
                    {direct && last ? (
                      <text x={Math.min(last[0] + 6, width - MARGIN.right)} y={last[1]} dy="0.32em" className="cj-chart__direct-label" textAnchor={last[0] + 80 > width ? 'end' : 'start'}>
                        {s.label}
                      </text>
                    ) : null}
                  </g>
                )
              })}
              <MarkerLines markers={markers} categories={categories} band={band} height={height} />
            </svg>
          ) : null}
          <ChartTooltip state={tooltip} onClose={() => setTooltip(null)} />
        </div>
      )}
    </ChartFrame>
  )
}
