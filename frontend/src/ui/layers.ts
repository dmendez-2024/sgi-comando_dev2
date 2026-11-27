/**
 * Capas por portal y Escape por capas (CAJ-STD-UI-001 §3.9, §5.13–§5.16).
 *
 * - Menús, listas, popovers, tooltips, paneles, diálogos y toasts se montan en
 *   `#cj-layers` (hermano de `#root`), nunca dentro de un contenedor con `overflow`.
 * - Un panel o diálogo modal pone `inert` en `#root` (nunca en `#cj-layers`).
 * - Escape cierra **una** capa por pulsación, de arriba abajo: tooltip, menú o popover,
 *   toasts (todos a la vez), diálogo y, por último, panel lateral.
 */
import { useEffect, useRef } from 'react'

export type LayerKind = 'panel' | 'dialog' | 'toast' | 'popover' | 'tooltip'

const LEVEL: Record<LayerKind, number> = {
  panel: 1,
  dialog: 2,
  toast: 3,
  popover: 4,
  tooltip: 5,
}

interface EscapeEntry {
  id: number
  kind: LayerKind
  handler: () => void
}

let entries: EscapeEntry[] = []
let sequence = 0
let listening = false

function topEntry(): EscapeEntry | undefined {
  let best: EscapeEntry | undefined
  for (const entry of entries) {
    if (!best || LEVEL[entry.kind] > LEVEL[best.kind] || (LEVEL[entry.kind] === LEVEL[best.kind] && entry.id > best.id)) {
      best = entry
    }
  }
  return best
}

function onKeyDown(event: KeyboardEvent) {
  if (event.key !== 'Escape' || event.defaultPrevented) return
  const top = topEntry()
  if (!top) return
  event.preventDefault()
  event.stopPropagation()
  top.handler()
}

/** Registra una capa abierta; devuelve la función que la quita. */
export function registerEscapeLayer(kind: LayerKind, handler: () => void): () => void {
  sequence += 1
  const entry: EscapeEntry = { id: sequence, kind, handler }
  entries.push(entry)
  if (!listening && typeof document !== 'undefined') {
    document.addEventListener('keydown', onKeyDown)
    listening = true
  }
  return () => {
    entries = entries.filter((e) => e !== entry)
    if (entries.length === 0 && listening) {
      document.removeEventListener('keydown', onKeyDown)
      listening = false
    }
  }
}

/** Hook: mientras `active`, Escape llama a `onEscape` cuando esta capa es la de arriba. */
export function useEscapeLayer(kind: LayerKind, active: boolean, onEscape: () => void): void {
  const handlerRef = useRef(onEscape)
  useEffect(() => {
    handlerRef.current = onEscape
  })
  useEffect(() => {
    if (!active) return undefined
    return registerEscapeLayer(kind, () => handlerRef.current())
  }, [kind, active])
}

/** ¿Hay alguna capa del tipo indicado abierta? (los toasts consultan si hay panel). */
export function hasOpenLayer(kind: LayerKind): boolean {
  return entries.some((entry) => entry.kind === kind)
}

/** Nodo `#cj-layers`; si no existe (pruebas), se crea después de `#root`. */
export function getLayersRoot(): HTMLElement {
  let node = document.getElementById('cj-layers')
  if (!node) {
    node = document.createElement('div')
    node.id = 'cj-layers'
    document.body.append(node)
  }
  return node
}

const inertTokens = new Set<symbol>()

/** `inert` en `#root` mientras haya al menos un modal abierto (con conteo de referencias). */
export function setAppInert(token: symbol, inert: boolean): void {
  if (inert) inertTokens.add(token)
  else inertTokens.delete(token)
  const root = document.getElementById('root')
  if (!root) return
  if (inertTokens.size > 0) root.setAttribute('inert', '')
  else root.removeAttribute('inert')
}
