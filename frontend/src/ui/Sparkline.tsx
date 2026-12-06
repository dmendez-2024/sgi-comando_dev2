/**
 * Minigráfico de tendencia para tarjetas KPI (CAJ-STD-UI-001 §11): el SVG vive en
 * `ui/`, las páginas solo pasan los valores. Sin histórico dibuja una línea en 0.
 */
export function Sparkline({ values, color, className }: { values: number[]; color: string; className?: string }) {
  const hasHistory = values.length >= 2
  const series = hasHistory ? values : [0, 0]
  const min = Math.min(...series)
  const span = Math.max(1, Math.max(...series) - min)
  const path = series.map((value, index) => `${index ? 'L' : 'M'}${Math.round(index * 700 / (series.length - 1)) / 10} ${Math.round((25 - (value - min) * 19 / span) * 10) / 10}`).join(' ')
  const label = hasHistory ? 'Tendencia histórica' : 'Sin histórico disponible: línea en 0 por defecto'
  return <svg className={className} viewBox="0 0 72 32" role="img" aria-label={label}><title>{label}</title><path d={path} stroke={color} /></svg>
}
