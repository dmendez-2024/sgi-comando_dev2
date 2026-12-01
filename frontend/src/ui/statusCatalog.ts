/**
 * Catálogo de estados (anexo B): estado → texto → tono → ícono. B.1 son los comunes
 * del ecosistema y B.2 los de SIC: Recursos Financieros. `icon: null` = el badge lleva
 * punto. Un estado nuevo requiere aprobación del dueño del estándar (§3.3): no se agrega
 * aquí sin ella.
 *
 * Los catálogos de cada dominio (UI_SPEC §1.9: estado de la obligación, de la operación
 * de financiamiento, de la promesa…) viven en su módulo y se escriben con el mismo
 * mecanismo: `defineStatus` para cada estado, `StatusCatalog` para el mapa y
 * `<StatusBadge status={código} catalog={CATÁLOGO} />` (o `definition`) para mostrarlo.
 */
import {
  Activity,
  Ban,
  BadgeCheck,
  CalendarClock,
  ChartPie,
  Check,
  CheckCheck,
  CircleCheck,
  CircleDashed,
  CircleMinus,
  CirclePause,
  CircleX,
  ClockAlert,
  Download,
  Eye,
  FilePen,
  FileSymlink,
  FlaskConical,
  Handshake,
  Hourglass,
  Landmark,
  Lock,
  LockKeyhole,
  MessageSquareWarning,
  OctagonX,
  Plug,
  SignalHigh,
  SignalLow,
  SignalMedium,
  Star,
  ThumbsUp,
  TriangleAlert,
  Unplug,
  type LucideIcon,
} from 'lucide-react'

export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger' | 'accent'

export interface StatusDefinition {
  label: string
  tone: Tone
  icon: LucideIcon | null
}

/** Define un estado: texto, tono e ícono Lucide (`null` = punto). */
export function defineStatus(label: string, tone: Tone, icon: LucideIcon | null = null): StatusDefinition {
  return { label, tone, icon }
}

const s = defineStatus

/** Catálogo de un dominio: código del backend → definición (UI_SPEC §1.9). */
export type StatusCatalog<K extends string = string> = Readonly<Record<K, StatusDefinition>>

/**
 * Definición de `code` en `catalog`. Un código que el catálogo no conoce se muestra tal
 * cual en tono neutro con punto (o `fallback`), nunca vacío.
 */
export function statusFrom(catalog: Readonly<Partial<Record<string, StatusDefinition>>>, code: string, fallback?: StatusDefinition): StatusDefinition {
  const known = Object.prototype.hasOwnProperty.call(catalog, code) ? catalog[code] : undefined
  return known ?? fallback ?? defineStatus(code, 'neutral')
}

/** B.1 · estados comunes del ecosistema. */
export const COMMON_STATUSES = {
  PENDIENTE_APROBACION: s('Pendiente de aprobación', 'warning', Hourglass),
  APROBADO: s('Aprobado', 'info', CircleCheck),
  RECHAZADO: s('Rechazado', 'danger', OctagonX),
  BORRADOR: s('Borrador', 'neutral', FilePen),
  ANULADO: s('Anulado', 'neutral', Ban),
  CANCELADO: s('Cancelado', 'neutral', Ban),
  ACTIVO: s('Activo', 'success'),
  INACTIVO: s('Inactivo', 'neutral'),
  SUSPENDIDO: s('Suspendido', 'warning'),
  VIGENTE: s('Vigente', 'success'),
  NO_VIGENTE: s('No vigente', 'neutral'),
  PRIORIDAD_ALTA: s('Alta', 'danger', SignalHigh),
  PRIORIDAD_MEDIA: s('Media', 'warning', SignalMedium),
  PRIORIDAD_BAJA: s('Baja', 'neutral', SignalLow),
  CONECTADA: s('Conectada', 'success', Plug),
  DEGRADADA: s('Degradada', 'warning', Activity),
  SIN_CONEXION: s('Sin conexión', 'danger', Unplug),
  MANUAL_PENDING: s('Pendiente', 'neutral', CirclePause),
  SIMULADA: s('Simulada (UAT)', 'accent', FlaskConical),
  SOLO_LECTURA: s('Solo lectura', 'accent', LockKeyhole),
  IMPORTADO: s('Importado', 'accent', Download),
} as const satisfies Record<string, StatusDefinition>

/** B.2 · SIC: Recursos Financieros. */
export const RRFF_STATUSES = {
  POR_PROGRAMAR: s('Por programar', 'neutral', CircleDashed),
  PROGRAMADO: s('Programado', 'info', CalendarClock),
  CONFIRMADO: s('Confirmado', 'info', BadgeCheck),
  POR_VENCER: s('Por vencer', 'warning', ClockAlert),
  VENCIDO: s('Vencido', 'danger', TriangleAlert),
  EJECUTADO: s('Ejecutado', 'success', Check),
  CONCILIADO: s('Conciliado', 'success', CheckCheck),
  PARCIAL: s('Parcial', 'warning', ChartPie),
  FINANCIADO: s('Financiado', 'accent', Landmark),
  FACTORIZADO: s('Factorizado', 'accent', FileSymlink),
  EN_DISPUTA: s('En disputa', 'warning', MessageSquareWarning),
  BLOQUEADO: s('Bloqueado', 'danger', Lock),
  IBP_EXCELENTE: s('Excelente', 'success', Star),
  IBP_BUENO: s('Bueno', 'info', ThumbsUp),
  IBP_REGULAR: s('Regular', 'warning', CircleMinus),
  IBP_EN_OBSERVACION: s('En observación', 'danger', Eye),
  PROMESA_VIGENTE: s('Promesa vigente', 'info', Handshake),
  PROMESA_CUMPLIDA: s('Promesa cumplida', 'success', Check),
  PROMESA_INCUMPLIDA: s('Promesa incumplida', 'danger', CircleX),
  PENDIENTE_LIQUIDACION: s('Pendiente de liquidación', 'warning'),
  APROBADA: s('Aprobada', 'info', CircleCheck),
  ACTIVA: s('Activa', 'success'),
  CERRADA: s('Cerrada', 'success'),
  CANCELADA: s('Cancelada', 'neutral', Ban),
} as const satisfies Record<string, StatusDefinition>

export const STATUS_CATALOG = { ...COMMON_STATUSES, ...RRFF_STATUSES } as const

export type StatusCode = keyof typeof STATUS_CATALOG

export function isStatusCode(code: string): code is StatusCode {
  return Object.prototype.hasOwnProperty.call(STATUS_CATALOG, code)
}

/** Definición de un estado; `undefined` si el código no está en el catálogo. */
export function getStatus(code: string): StatusDefinition | undefined {
  return isStatusCode(code) ? STATUS_CATALOG[code] : undefined
}
