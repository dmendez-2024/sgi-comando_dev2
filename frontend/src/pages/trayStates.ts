/**
 * Estados de un caso de la bandeja según la pizarra de Operaciones: Gestión (administrativo), Cumplimiento VISINT y
 * Cumplimiento Monitoreo. La gestión cambia por familia: R = Relevo, P/Can = Patrulla y Consigna, B = Bitácora.
 * Se derivan de lo que ya trae la Consola (incumplimiento del turno, excepción de VISINT y decisión del monitorista);
 * las ejecuciones sin incumplimiento ni excepción (pendientes, en curso, aprobadas por VISINT) llegan ya con su estado.
 */
export type StateTone = 'info' | 'warning' | 'danger' | 'success' | 'neutral';
export type StateChip = {label: string; tone: StateTone; note?: string};
export type CaseStates = {family: 'R' | 'P/Can' | 'B' | 'N'; management: StateChip; visint: StateChip | null; monitoring: StateChip | null};

/**
 * Sufijo «(con obs)»: relevo con un activo dañado o no encontrado, relevo enviado tarde o foto rechazada por VISINT. El texto libre
 * del Agente no lo pone (ConsoleStateFilter en el servidor).
 */
export const WITH_OBSERVATION = ' (con obs)';
const OBS = (label: string) => label + WITH_OBSERVATION;
/** Estados de gestión de cada familia (pizarra). */
export const MANAGEMENT_BY_FAMILY: Record<CaseStates['family'], readonly string[]> = {
  R: ['Pendiente', 'En curso', 'Efectuado', OBS('Efectuado'), 'Tardío', 'No efectuado'],
  'P/Can': ['Pendiente', 'En curso', 'Efectuado', OBS('Efectuado'), 'Efectuado parcialmente', OBS('Efectuado parcialmente'), 'No efectuado'],
  B: ['En curso', 'Efectuado', OBS('Efectuado')],
  /** Novedad (Hallazgo, Vulnerabilidad e Incidente): su gestión en Novedades o Alarmas. */
  N: ['Pendiente', 'En curso', 'Efectuado', 'No efectuado'],
};
/** Todos los estados de gestión, en el orden de la pizarra. */
const MANAGEMENT_ORDER = ['Pendiente', 'En curso', 'Efectuado', OBS('Efectuado'), 'Efectuado parcialmente', OBS('Efectuado parcialmente'), 'Tardío', 'No efectuado'];
/**
 * Estados que el sistema puede producir hoy en cada tipo (el filtro no ofrece opciones que nunca traen resultados):
 * la Patrulla no tiene Pendiente (no se detecta la ronda programada antes de iniciarla) y la Consigna ad hoc
 * solo se ve al ejecutarse o al vencer (sin Pendiente, En curso ni Efectuado parcialmente).
 */
const MANAGEMENT_BY_TYPE: Record<string, readonly string[]> = {
  /** Los relevos Pendientes (T−59 a T−10) no se listan en la Consola: se ven en Consignas. */
  Relevo: ['En curso', 'Efectuado', OBS('Efectuado'), 'Tardío', 'No efectuado'],
  Patrulla: ['En curso', 'Efectuado', OBS('Efectuado'), 'Efectuado parcialmente', OBS('Efectuado parcialmente'), 'No efectuado'],
  'Consigna ad hoc': ['Efectuado', OBS('Efectuado'), 'No efectuado'],
};
/** Estados de gestión con ejecución y evidencia: solo en ellos hay Cumplimiento VISINT y Monitoreo. */
export const EVIDENCE_STATES: readonly string[] = ['En curso', 'Efectuado', OBS('Efectuado'), 'Efectuado parcialmente', OBS('Efectuado parcialmente')];

/** Motivo de «(con obs)» de una patrulla o una consigna: solo puede ser su foto rechazada (VISINT_REJECTED_REASON en el servidor). */
export const VISINT_REJECTED_REASON = 'Foto rechazada por VISINT';
/** «Efectuado» y «Efectuado parcialmente» pasan a su variante «(con obs)» cuando el servidor da un motivo. */
export const withObservation = (label: string, reason?: string | null): string =>
  (label === 'Efectuado' || label === 'Efectuado parcialmente') && !!reason?.trim() ? OBS(label) : label;
const baseState = (label: string) => label.endsWith(WITH_OBSERVATION) ? label.slice(0, -WITH_OBSERVATION.length) : label;
/** Estados de gestión del tipo elegido (o todos los posibles si no hay tipo). */
export const managementOptions=(trayType: string): string[] => {
  const family = FAMILY[trayType];
  return [...(MANAGEMENT_BY_TYPE[trayType] ?? (family ? MANAGEMENT_BY_FAMILY[family] : MANAGEMENT_ORDER))];
};
export const REVIEW_STATES = ['Pendiente', 'Rechazado', 'Aprobado'] as const;
/** Cumplimiento Comando (pizarra): el rechazo se separa según haya o no sanción. */
export const MONITORING_STATES = ['Pendiente', 'Rechazado sin sanción', 'Rechazado con sanción', 'Aprobado'] as const;

/** Estado de la sanción (sanction.status) en palabras, para la nota del estado de Comando. */
export const SANCTION_STATUS: Record<string, string> = {PENDING_APPROVAL: 'pendiente de aprobación', APPROVED: 'aprobada', REGISTERED: 'registrada',
  IMPUGNED: 'impugnada', FIRM: 'firme', ANNULLED: 'anulada', REJECTED: 'rechazada'};
/** Una sanción anulada o rechazada ya no cuenta: el caso queda «Rechazado sin sanción». */
const liveSanction = (status?: string | null) => !!status && status !== 'ANNULLED' && status !== 'REJECTED';
/**
 * Rechazo de Comando con o sin sanción. Solo refleja si existe una sanción vigente; su circuito (aprobación de las graves,
 * 72 h de impugnación, avisos de DHO) sigue en la pantalla de Sanciones y aquí se ve como nota.
 */
export const rejectedState = (sanctionStatus?: string | null, pendingNote?: string): StateChip => {
  const note = sanctionStatus ? `Sanción ${SANCTION_STATUS[sanctionStatus] ?? sanctionStatus.toLowerCase()}` : pendingNote;
  return liveSanction(sanctionStatus)
    ? {label: 'Rechazado con sanción', tone: 'danger', note}
    : {label: 'Rechazado sin sanción', tone: 'danger', note};
};

const FAMILY: Record<string, CaseStates['family']> = {Relevo: 'R', Patrulla: 'P/Can', 'Consigna ad hoc': 'P/Can', 'Bitácora': 'B'};

export const managementTone = (state: string): StateTone => {
  const label = baseState(state);
  return label === 'Efectuado' ? 'success' : label === 'Efectuado parcialmente' || label === 'Tardío' || label === 'Pendiente' ? 'warning'
    : label === 'No efectuado' ? 'danger' : label === 'En curso' ? 'info' : 'neutral';
};
export const reviewTone = (label: string): StateTone => label === 'Aprobado' ? 'success' : label.startsWith('Rechazado') ? 'danger' : label === 'Pendiente' ? 'warning' : 'neutral';

type Source = {
  trayType: string; cumplimiento: string; momentDetail?: string; id: string;
  /** Título del caso (p. ej. «Relevo no realizado»): con el momento decide el estado del relevo. */
  title?: string;
  visint?: {consoleStatus?: string; management?: string | null; monitorDecision: 'CONFIRMED' | 'DISMISSED' | null; monitorComment?: string | null; findings?: string | null; agentObservation?: string | null; sanctionStatus?: string | null; patrol?: {finishedAt: string | null} | null};
  /**
   * sanctionStatus: sanción automática del sistema (patrulla no ejecutada, consigna no cumplida). incident: el incidente más
   * reciente emitido desde el incumplimiento (su estado y la sanción que generó).
   */
  nonCompliance?: {kind: string; sanctionStatus?: string | null; incident?: {status: string; sanctionStatus?: string | null}};
  /** observationReason: motivo de «(con obs)» (x.observation_reason en ConsoleExecutionResource). */
  execution?: {management: string; visint: string | null; monitoring: string | null; observationReason?: string | null};
  /** Hallazgo, Vulnerabilidad o Incidente (reporte, incidente de Comando o alarma): estado de gestión del reporte (PENDING, CONFIRMED, APPROVED…). */
  report?: {status: string};
};

/**
 * Gestión de un Hallazgo, Vulnerabilidad o Incidente con los estados de la pizarra de Consigna, según su estado en Novedades
 * (o en Alarmas): recibido = Pendiente; confirmado o reconocido = En curso; aprobado, finalizado, corregido o resuelto =
 * Efectuado; descartado = No efectuado. VISINT no revisa estas novedades (No aplica) y Comando resuelve igual que en Consigna.
 */
const REPORT_STATES: Record<string, {management: string; monitoring: StateChip}> = {
  PENDING: {management: 'Pendiente', monitoring: {label: 'Pendiente', tone: 'warning'}},
  NEW: {management: 'Pendiente', monitoring: {label: 'Pendiente', tone: 'warning'}},
  CONFIRMED: {management: 'En curso', monitoring: {label: 'Pendiente', tone: 'warning', note: 'Novedad confirmada; falta aprobarla'}},
  ACKNOWLEDGED: {management: 'En curso', monitoring: {label: 'Pendiente', tone: 'warning', note: 'Alarma reconocida'}},
  APPROVED: {management: 'Efectuado', monitoring: {label: 'Aprobado', tone: 'success', note: 'Novedad aprobada'}},
  FINALIZED: {management: 'Efectuado', monitoring: {label: 'Aprobado', tone: 'success', note: 'Novedad finalizada'}},
  CORRECTED: {management: 'Efectuado', monitoring: {label: 'Aprobado', tone: 'success', note: 'Novedad corregida'}},
  RESOLVED: {management: 'Efectuado', monitoring: {label: 'Aprobado', tone: 'success', note: 'Alarma resuelta'}},
  DISCARDED: {management: 'No efectuado', monitoring: {label: 'Rechazado sin sanción', tone: 'danger', note: 'Novedad descartada'}},
};
/** Rol de quien decidió una novedad (actor_role de su historial) en palabras; un código desconocido se muestra tal cual. */
const REPORT_ROLES: Record<string, string> = {AGENTE_SEGURIDAD: 'Agente de Seguridad', SUPERVISOR_SEGURIDAD: 'Supervisor de Seguridad',
  COORDINADOR_COMPANIA: 'Coordinador de Compañía', ASISTENTE_COORDINACION: 'Asistente de Operaciones', OPERADOR: 'Operador', SYSTEM: 'Sistema (STC)',
  MONITOR: 'Monitorista', SUPERVISOR: 'Supervisor de Seguridad',
  'Coordinador de Compañia': 'Coordinador de Compañía', 'Agente de seguridad': 'Agente de Seguridad', PRESIDENTE: 'Presidente',
  GERENCIA_GENERAL: 'Gerente General', DIRECTOR_OPERACIONES_LATAM: 'Director de Operaciones LATAM',
  DIRECTOR_OPERACIONES_NACIONAL: 'Director Nacional de Operaciones', DIRECTOR_NACIONAL: 'Director Nacional de Operaciones',
  DIRECTOR_ZONAL: 'Director Zonal de Operaciones', JEFE_REGIONAL: 'Jefe Regional de Operaciones'};
export const reportRoleLabel = (role?: string | null): string => role ? REPORT_ROLES[role] ?? role : '';
/** Estados de una novedad o alarma según su estado propio (desconocido = recibida). */
export const reportStates = (status: string) => REPORT_STATES[status] ?? REPORT_STATES.PENDING;

/** null si el caso no es de una de las tres familias o no tiene ejecución ni incumplimiento detrás (alarmas, hallazgos…). */
export function caseStates(row: Source): CaseStates | null {
  if (row.report)
  {
    const state = reportStates(row.report.status);
    return {family: 'N', management: {label: state.management, tone: managementTone(state.management)}, visint: null, monitoring: state.monitoring};
  }
  const family = FAMILY[row.trayType];
  if (!family) return null;
  const chip = (label: string, tone: StateTone, note?: string): StateChip => ({label, tone, note});
  const none = null;
  /** Cumplimiento Monitoreo sin decisión de Comando: Pendiente. Control de accesos (Bitácora) no tiene Monitoreo en la pizarra. */
  const undecided = family === 'B' ? none : chip('Pendiente', 'warning');

  if (row.execution) {
    const e = row.execution;
    const management = withObservation(e.management, e.observationReason);
    // Evidencia aprobada por VISINT en una ejecución terminada: no genera excepción ni llega al monitorista, así que no queda una
    // decisión por tomar. Se resuelve como Aprobado para que «Pendiente» solo muestre lo que de verdad espera a Comando. Una ronda
    // aún en curso sigue Pendiente aunque sus primeros hitos estén aprobados.
    const resolved = e.monitoring ? chip(e.monitoring, reviewTone(e.monitoring))
      : e.visint === 'Aprobado' && e.management !== 'En curso' && undecided ? chip('Aprobado', 'success', 'Aprobado por VISINT') : undecided;
    return {family, management: chip(management, managementTone(management)),
      visint: e.visint ? chip(e.visint, reviewTone(e.visint)) : none, monitoring: resolved};
  }
  if (row.visint) {
    const v = row.visint;
    const done = v.patrol && !v.patrol.finishedAt ? 'En curso' : v.management === 'Tardío' ? 'Tardío' : OBS('Efectuado'); // rechazada por VISINT: siempre «(con obs)»
    const decision = v.monitorDecision;
    return {
      family,
      management: chip(done, managementTone(done)),
      visint: chip('Rechazado', 'danger'),
      // Mismo criterio que el servidor (estado de la excepción completa): pendiente si algo sigue sin decidir.
      monitoring: v.consoleStatus
        ? (v.consoleStatus === 'PENDING' ? chip('Pendiente', 'warning') : v.consoleStatus === 'DISCARDED' ? chip('Aprobado', 'success')
          // APPROVED: el monitorista dijo «no cumple» pero aún no emitió el incidente (con o sin sanción).
          : rejectedState(v.sanctionStatus, v.consoleStatus === 'APPROVED' ? 'Incidente por emitir' : undefined))
        : decision === 'CONFIRMED' ? rejectedState(v.sanctionStatus) : decision === 'DISMISSED' ? chip('Aprobado', 'success') : chip('Pendiente', 'warning'),
    };
  }
  if (row.id.startsWith('visint-pending:'))
    return {family, management: chip('Efectuado', 'success'), visint: chip('Pendiente', 'warning'), monitoring: chip('Pendiente', 'warning')};

  if (row.nonCompliance) {
    const text = `${row.title ?? ''} ${row.momentDetail ?? ''}`;
    let label: string;
    // Relevo, igual que la línea de tiempo del detalle: sin relevo es Tardío de T−10 a T+120 y No efectuado desde T+120
    // («Puesto sin cobertura») o al cerrar el turno («Cerró sin relevo»). Asignado después del inicio, la cobertura tardía
    // lo excusa: queda «Asignación tardía» = Tardío aunque el turno ya haya cerrado.
    // Relevo enviado tarde: ya se ejecutó, «Efectuado (con obs)» como su ejecución y Consignas.
    if (family === 'R') label = /registrado a tiempo/i.test(text) ? 'Efectuado' // con incidente emitido, pero sí llegó a tiempo
      : /registrado fuera de hora|registrado tarde/i.test(text) ? OBS('Efectuado')
      : /asignado fuera de hora|asignación tardía/i.test(text) ? 'Tardío'
      : /cerró sin relevo|no realizado|sin cobertura/i.test(text) ? 'No efectuado' : 'Tardío';
    else label = row.cumplimiento === 'Parcial' ? 'Efectuado parcialmente' : 'No efectuado';
    // Pizarra: No efectuado pasa directo a Comando «Rechazado con sanción» cuando el sistema ya generó la sanción automática.
    // Si no, Comando lo resuelve al emitir el incidente (con o sin sanción); mientras tanto queda Pendiente.
    const sanction = row.nonCompliance.sanctionStatus, incident = row.nonCompliance.incident;
    return {family, management: chip(label, managementTone(label)), visint: none,
      monitoring: sanction ? rejectedState(sanction) : incident && incident.status !== 'DRAFT' ? rejectedState(incident.sanctionStatus, 'Incidente emitido') : undecided};
  }
  return null;
}
