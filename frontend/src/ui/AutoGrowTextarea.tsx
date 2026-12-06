/**
 * Área de texto de una línea que crece con el contenido hasta `maxHeight` (barra de
 * mensajes de un chat). Es un control especializado: la pantalla lo coloca dentro de su
 * propia barra (con adjuntar y enviar), por eso no lleva la caja ni el rótulo visible de
 * `Textarea`; el nombre accesible llega por `aria-label`.
 */
import { useEffect, useRef, type TextareaHTMLAttributes } from 'react'

export type AutoGrowTextareaProps = Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'rows'> & {
  'aria-label': string
  /** Alto máximo en píxeles antes de mostrar desplazamiento. */
  maxHeight: number
}

export function AutoGrowTextarea({ maxHeight, value, ...rest }: AutoGrowTextareaProps) {
  const field = useRef<HTMLTextAreaElement>(null)
  useEffect(() => {
    const element = field.current
    if (!element) return
    element.style.height = 'auto'
    element.style.height = `${Math.min(element.scrollHeight, maxHeight)}px`
  }, [value, maxHeight])
  return <textarea {...rest} ref={field} rows={1} value={value} />
}
