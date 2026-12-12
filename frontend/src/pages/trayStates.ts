/**
 * Estados de un caso de la bandeja según la pizarra de Operaciones: Gestión (administrativo), Cumplimiento VISINT y
 * Cumplimiento Monitoreo. La gestión cambia por familia: R = Relevo, P/Can = Patrulla y Consigna, B = Bitácora.
 * Se derivan de lo que ya trae la Consola (incumplimiento del turno, excepción de VISINT y decisión del monitorista);
 * las ejecuciones sin incumplimiento ni excepción (pendientes, en curso, aprobadas por VISINT) llegan ya con su estado.
 */
export type StateTone = 'info' | 'warning' | 'danger' | 'success' | 'neutral';
export type StateChip = {label: string; tone: StateTone; note?: string};
export type CaseStates = {family: 'R' | 'P/Can' | 'B'; management: StateChip; visint: StateChip | null; monitoring: StateChip | null};

/** Estados de gestión de cada familia (pizarra). */
export const MANAGEMENT_BY_FAMILY: Record<CaseStates['family'], readonly string[]> = {
  R: ['Pendiente', 'En curso', 'Efectuado', 'Tardío', 'No efectuado'],
  'P/Can': ['Pendiente', 'En curso', 'Efectuado parcialmente', 'Efectuado', 'No efectuado'],
  B: ['En curso', 'Efectuado'],
};
/** Todos los estados de gestión, en el orden de la pizarra. */
const MANAGEMENT_ORDER = ['Pendiente', 'En curso', 'Efectuado parcialmente', 'Efectuado', 'Tardío', 'No efectuado'];
/**
 * Estados que el sistema puede producir hoy en cada tipo (el filtro no ofrece opciones que nunca traen resultados):
 * la Patrulla no tiene Pendiente (no se detecta la ronda programada antes de iniciarla) y la Consigna ad hoc
 * solo se ve al ejecutarse o al vencer (sin Pendiente, En curso ni Efectuado parcialmente).
 */
const MANAGEMENT_BY_TYPE: Record<string, readonly string[]> = {
  Patrulla: ['En curso', 'Efectuado parcialmente', 'Efectuado', 'No efectuado'],
  'Consigna ad hoc': ['Efectuado', 'No efectuado'],
};
/** Estados de gestión del tipo elegido (o todos los posibles si no hay tipo). */
export const managementOptions=(trayType: string): string[] => {
  const family = FAMILY[trayType];
  return [...(MANAGEMENT_BY_TYPE[trayType] ?? (family ? MANAGEMENT_BY_FAMILY[family] : MANAGEMENT_ORDER))];
};
export const REVIEW_STATES = ['Pendiente', 'Rechazado', 'Aprobado'] as const;

const FAMILY: Record<string, CaseStates['family']> = {Relevo: 'R', Patrulla: 'P/Can', 'Consigna ad hoc': 'P/Can', 'Bitácora': 'B'};

export const managementTone = (label: string): StateTone =>
  label === 'Efectuado' ? 'success' : label === 'Efectuado parcialmente' || label === 'Tardío' || label === 'Pendiente' ? 'warning'
    : label === 'No efectuado' ? 'danger' : label === 'En curso' ? 'info' : 'neutral';
export const reviewTone = (label: string): StateTone => label === 'Aprobado' ? 'success' : label === 'Rechazado' ? 'danger' : label === 'Pendiente' ? 'warning' : 'neutral';

type Source = {
  trayType: string; cumplimiento: string; momentDetail?: string; id: string;
  visint?: {consoleStatus?: string; management?: string | null; monitorDecision: 'CONFIRMED' | 'DISMISSED' | null; monitorComment?: string | null; findings?: string | null; patrol?: {finishedAt: string | null} | null};
  nonCompliance?: {kind: string};
  execution?: {management: string; visint: string | null; monitoring: string | null};
};

/** null si el caso no es de una de las tres familias o no tiene ejecución ni incumplimiento detrás (alarmas, hallazgos…). */
export function caseStates(row: Source): CaseStates | null {
  const family = FAMILY[row.trayType];
  if (!family) return null;
  const chip = (label: string, tone: StateTone, note?: string): StateChip => ({label, tone, note});
  const none = null;

  if (row.execution) {
    const e = row.execution;
    return {family, management: chip(e.management, managementTone(e.management)),
      visint: e.visint ? chip(e.visint, reviewTone(e.visint)) : none, monitoring: e.monitoring ? chip(e.monitoring, reviewTone(e.monitoring)) : none};
  }
  if (row.visint) {
    const v = row.visint;
    const done = v.patrol && !v.patrol.finishedAt ? 'En curso' : v.management === 'Tardío' ? 'Tardío' : 'Efectuado';
    const decision = v.monitorDecision;
    return {
      family,
      management: chip(done, managementTone(done)),
      visint: chip('Rechazado', 'danger'),
      // Mismo criterio que el servidor (estado de la excepción completa): pendiente si algo sigue sin decidir.
      monitoring: v.consoleStatus
        ? (v.consoleStatus === 'PENDING' ? chip('Pendiente', 'warning') : v.consoleStatus === 'DISCARDED' ? chip('Aprobado', 'success') : chip('Rechazado', 'danger'))
        : decision === 'CONFIRMED' ? chip('Rechazado', 'danger') : decision === 'DISMISSED' ? chip('Aprobado', 'success') : chip('Pendiente', 'warning'),
    };
  }
  if (row.id.startsWith('visint-pending:'))
    return {family, management: chip('Efectuado', 'success'), visint: chip('Pendiente', 'warning'), monitoring: chip('Pendiente', 'warning')};

  if (row.nonCompliance) {
    const text = `${row.momentDetail ?? ''}`;
    let label: string;
    if (family === 'R') label = /cerró sin relevo|no realizado/i.test(text) ? 'No efectuado' : 'Tardío';
    else label = row.cumplimiento === 'Parcial' ? 'Efectuado parcialmente' : 'No efectuado';
    return {family, management: chip(label, managementTone(label)), visint: none, monitoring: none};
  }
  return null;
}
