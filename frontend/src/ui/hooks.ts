/**
 * Hooks compartidos del kit: consultas de medio, presencia con transición de salida,
 * medida de ancho y posición de capas ancladas (menús, listas, tooltips).
 */
import { useCallback, useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore, type RefObject } from 'react'
import { TRANSITION_FALLBACK_MS } from './timing'

/** Puntos de quiebre del estándar (§3.9): en JS se usan los mismos cinco valores. */
export const BREAKPOINTS = { sm: 640, md: 768, lg: 1024, xl: 1280, xxl: 1536 } as const
export type Breakpoint = keyof typeof BREAKPOINTS

export function minWidthQuery(bp: Breakpoint): string {
  return `(min-width: ${BREAKPOINTS[bp]}px)`
}

/** `true` mientras la consulta de medio se cumple (con `matchMedia`). */
export function useMediaQuery(query: string): boolean {
  const subscribe = useCallback(
    (onChange: () => void) => {
      if (typeof window === 'undefined' || !window.matchMedia) return () => undefined
      const list = window.matchMedia(query)
      list.addEventListener('change', onChange)
      return () => list.removeEventListener('change', onChange)
    },
    [query],
  )
  const getSnapshot = useCallback(
    () => (typeof window !== 'undefined' && !!window.matchMedia ? window.matchMedia(query).matches : false),
    [query],
  )
  return useSyncExternalStore(subscribe, getSnapshot, () => false)
}

/** `true` desde el ancho indicado (`min-width`). */
export function useMinWidth(bp: Breakpoint): boolean {
  return useMediaQuery(minWidthQuery(bp))
}

/** Preferencia de movimiento reducido (para `scrollIntoView` y `scrollTo`, §3.9). */
export function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && !!window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

/** `behavior` de desplazamiento por script según la preferencia de movimiento. */
export function scrollBehavior(): ScrollBehavior {
  return prefersReducedMotion() ? 'auto' : 'smooth'
}

export type PresenceState = 'open' | 'closed'

/**
 * Montaje con transición: al abrir monta y pasa a `open` en el siguiente cuadro; al
 * cerrar pasa a `closed` y desmonta con `transitionend` o, como respaldo, con un
 * temporizador algo mayor que `--cj-duration-slow` (§3.9).
 */
export function usePresence(open: boolean): { mounted: boolean; state: PresenceState; onTransitionEnd: () => void } {
  const [mounted, setMounted] = useState(open)
  const [state, setState] = useState<PresenceState>(open ? 'open' : 'closed')

  useEffect(() => {
    if (open) {
      setMounted(true)
      const frame = requestAnimationFrame(() => setState('open'))
      return () => cancelAnimationFrame(frame)
    }
    setState('closed')
    const timer = setTimeout(() => setMounted(false), TRANSITION_FALLBACK_MS)
    return () => clearTimeout(timer)
  }, [open])

  const onTransitionEnd = useCallback(() => {
    if (!open) setMounted(false)
  }, [open])

  return { mounted: mounted || open, state, onTransitionEnd }
}

/** Ancho del elemento con `ResizeObserver` (gráficos y KPI). */
export function useElementWidth<T extends HTMLElement>(): [RefObject<T | null>, number] {
  const ref = useRef<T | null>(null)
  const [width, setWidth] = useState(0)
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return undefined
    setWidth(el.getBoundingClientRect().width)
    if (typeof ResizeObserver === 'undefined') return undefined
    const observer = new ResizeObserver((records) => {
      const entry = records[0]
      if (entry) setWidth(entry.contentRect.width)
    })
    observer.observe(el)
    return () => observer.disconnect()
  }, [])
  return [ref, width]
}

export type Placement = 'bottom-start' | 'bottom-end' | 'top-start' | 'top' | 'bottom' | 'right-start'

export interface AnchoredPosition {
  top: number
  left: number
  minWidth: number
  placement: Placement
}

function flipVertical(placement: Placement): Placement {
  if (placement === 'bottom-start') return 'top-start'
  if (placement === 'bottom') return 'top'
  if (placement === 'top-start') return 'bottom-start'
  if (placement === 'top') return 'bottom'
  return placement
}

/**
 * Coordenadas `position: fixed` de una capa anclada a `anchor`. El hueco entre ambos lo
 * pone el CSS (`margin` con tokens según `data-placement`). Se recalcula al desplazar y
 * al cambiar el tamaño de la ventana; da la vuelta si no cabe.
 */
export function computePosition(anchor: DOMRect, floating: { width: number; height: number }, placement: Placement): AnchoredPosition {
  const vw = window.innerWidth
  const vh = window.innerHeight
  let chosen = placement
  const spaceBelow = vh - anchor.bottom
  const spaceAbove = anchor.top
  if (chosen.startsWith('bottom') && floating.height > spaceBelow && spaceAbove > spaceBelow) chosen = flipVertical(chosen)
  else if (chosen.startsWith('top') && floating.height > spaceAbove && spaceBelow > spaceAbove) chosen = flipVertical(chosen)

  let top: number
  let left: number
  switch (chosen) {
    case 'bottom-start':
      top = anchor.bottom
      left = anchor.left
      break
    case 'bottom-end':
      top = anchor.bottom
      left = anchor.right - floating.width
      break
    case 'bottom':
      top = anchor.bottom
      left = anchor.left + anchor.width / 2 - floating.width / 2
      break
    case 'top-start':
      top = anchor.top - floating.height
      left = anchor.left
      break
    case 'top':
      top = anchor.top - floating.height
      left = anchor.left + anchor.width / 2 - floating.width / 2
      break
    case 'right-start':
      top = anchor.top
      left = anchor.right
      if (left + floating.width > vw) left = Math.max(0, anchor.left - floating.width)
      break
  }
  left = Math.min(Math.max(0, left), Math.max(0, vw - floating.width))
  top = Math.min(Math.max(0, top), Math.max(0, vh - floating.height))
  return { top, left, minWidth: anchor.width, placement: chosen }
}

/** Posición de una capa anclada mientras `open`. */
export function useAnchoredPosition(
  anchorRef: RefObject<HTMLElement | null>,
  floatingRef: RefObject<HTMLElement | null>,
  open: boolean,
  placement: Placement = 'bottom-start',
): AnchoredPosition | null {
  const [position, setPosition] = useState<AnchoredPosition | null>(null)

  const update = useCallback(() => {
    const anchor = anchorRef.current
    const floating = floatingRef.current
    if (!anchor || !floating) return
    const rect = floating.getBoundingClientRect()
    setPosition(computePosition(anchor.getBoundingClientRect(), { width: rect.width, height: rect.height }, placement))
  }, [anchorRef, floatingRef, placement])

  useLayoutEffect(() => {
    if (!open) {
      setPosition(null)
      return undefined
    }
    update()
    window.addEventListener('resize', update)
    window.addEventListener('scroll', update, true)
    return () => {
      window.removeEventListener('resize', update)
      window.removeEventListener('scroll', update, true)
    }
  }, [open, update])

  return position
}

/** Valor que cambia solo después de `delay` ms sin cambios (búsqueda, §5.11). */
export function useDebouncedValue<T>(value: T, delay: number): T {
  const [debounced, setDebounced] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(value), delay)
    return () => clearTimeout(timer)
  }, [value, delay])
  return debounced
}

/** `true` cuando han pasado `delay` ms con `active` (carga larga, §5.19). */
export function useElapsed(active: boolean, delay: number): boolean {
  const [elapsed, setElapsed] = useState(false)
  useEffect(() => {
    setElapsed(false)
    if (!active) return undefined
    const timer = setTimeout(() => setElapsed(true), delay)
    return () => clearTimeout(timer)
  }, [active, delay])
  return elapsed
}
