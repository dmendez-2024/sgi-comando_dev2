/**
 * Control deslizante nativo (`type="range"`) para escalas cortas, por ejemplo niveles 1 a 5.
 * El kit no trae uno propio: el control vive en `ui/` (regla 7) y la pantalla le da su
 * nombre accesible (`aria-label` o un `<label htmlFor>`) y su estilo con su propia clase o variables CSS.
 */
import type { InputHTMLAttributes } from 'react'

export type RangeInputProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'type'>

export function RangeInput(props: RangeInputProps) {
  return <input {...props} type="range" />
}
