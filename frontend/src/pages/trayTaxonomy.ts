/**
 * Taxonomía de la bandeja (mapa de Tareas): Categoría → Tipo → Subtipo. Consigna agrupa lo que el guardia debe ejecutar
 * (Relevo, Bitácora, Patrulla, Consigna ad hoc); Novedades agrupa Hallazgo, Vulnerabilidad e Incidente.
 */

export const TAXONOMY_CATEGORIES = ['Consigna', 'Hallazgo', 'Vulnerabilidad', 'Incidente'] as const;
/** Categorías del grupo Novedades. */
export const NOVELTY_CATEGORIES: readonly string[] = ['Incidente', 'Vulnerabilidad', 'Hallazgo'];
export type TaxonomyCategory = (typeof TAXONOMY_CATEGORIES)[number];

export const CUMPLIMIENTO_VALUES = [
  'Tardío',
  'Omitida',
  'Parcial',
  'Observada',
  'Rechazada',
  'Pendiente VISINT',
  'Cumplida',
] as const;
export type Cumplimiento = (typeof CUMPLIMIENTO_VALUES)[number];

export type TraySource = 'CONSIGNAS' | 'NOVEDADES' | 'ALARMAS' | 'VISINT' | 'SANCIONES';

/** Fuentes de cada categoría. Las alarmas viven dentro de Incidente. La sanción no entra en esta jerarquía. */
export const CATEGORY_SOURCES: Record<TaxonomyCategory, TraySource[]> = {
  Consigna: ['CONSIGNAS', 'VISINT'],
  Incidente: ['NOVEDADES', 'ALARMAS'],
  Vulnerabilidad: ['NOVEDADES'],
  Hallazgo: ['NOVEDADES'],
};

export const TYPES_BY_CATEGORY: Record<TaxonomyCategory, readonly string[]> = {
  Consigna: ['Relevo', 'Bitácora', 'Patrulla', 'Consigna ad hoc'],
  Incidente: ['Alarma', 'Servicio', 'Seguridad', 'Administrativo'],
  Vulnerabilidad: ['Acceso', 'Perímetro', 'Interno'],
  Hallazgo: ['Orden', 'Limpieza', 'Mantenimiento', 'Estacionamiento', 'Componentes de seguridad'],
};

/** Subtipos que el filtro ofrece: solo los que llegan hoy (pánico y coacción). */
export const SUBTYPES_BY_TYPE: Record<string, readonly string[]> = {
  Alarma: ['Botón de pánico', 'Código de coacción'],
};

const PATROL_SCALE: readonly Cumplimiento[] = ['Omitida', 'Parcial', 'Observada', 'Rechazada', 'Pendiente VISINT', 'Cumplida'];

export const CUMPLIMIENTO_BY_TYPE: Record<string, readonly Cumplimiento[]> = {
  Relevo: ['Tardío'],
  Patrulla: PATROL_SCALE,
  'Consigna ad hoc': PATROL_SCALE,
};

export type TrayClass = {
  category: TaxonomyCategory | '';
  type: string;
  subtype: string;
  cumplimiento: Cumplimiento | '';
  /** Contexto del momento, distinto del cumplimiento. En relevo puede incluir Asignado fuera de hora. */
  moment: string;
};

const AREA: Record<string, string> = {SERVICE: 'Servicio', SECURITY: 'Seguridad', ADMINISTRATIVE: 'Administrativo'};

function named(value: string | undefined, options: readonly string[]): string {
  const text = (value ?? '').trim();
  return options.find(item => item.localeCompare(text, 'es', {sensitivity: 'base'}) === 0) ?? '';
}

/** Subtipos del tipo. Sin categoría o sin tipo, ninguno. */
export function subtypesFor(category: string, type: string): string[] {
  if (!category || !type) return [];
  return [...(SUBTYPES_BY_TYPE[type] ?? [])];
}

export function typesForCategory(category: string): string[] {
  if (!category) return [];
  return [...(TYPES_BY_CATEGORY[category as TaxonomyCategory] ?? [])];
}

/** Cumplimiento del tipo. Sin tipo con escala, ninguno. */
export function cumplimientoFor(_category: string, type: string): Cumplimiento[] {
  if (!type) return [];
  return [...(CUMPLIMIENTO_BY_TYPE[type] ?? [])];
}

export function noveltyApiType(category: string): string {
  if (category === 'Incidente' || category === 'Hallazgo' || category === 'Vulnerabilidad') return category;
  return '';
}

export function cumplimientoTone(value: string): 'info' | 'warning' | 'danger' | 'neutral' | 'accent' | 'success' {
  switch (value) {
    case 'Pendiente VISINT': return 'info';
    case 'Tardío':
    case 'Parcial': return 'warning';
    case 'Observada': return 'accent';
    case 'Omitida':
    case 'Rechazada': return 'danger';
    case 'Cumplida': return 'success';
    default: return 'neutral';
  }
}

/**
 * El cumplimiento de relevo es solo Tardío. El momento (sigue sin registro, cerró sin relevo,
 * asignado fuera de hora) queda en el título y en Ver.
 */
export function reliefClass(input: {title?: string; label?: string; shiftClosed?: boolean}): TrayClass {
  const text = `${input.title ?? ''} ${input.label ?? ''}`;
  // Asignación tardía: el título ya dice la causa; debajo va solo cómo sigue el relevo.
  // Relevo ya gestionado cuyo turno pasó a otro agente: no se dice si el nuevo registró o no.
  const moment = /gestionado con incidente/i.test(text)
    ? 'Gestionado con incidente'
    : /registrado fuera de hora|registrado tarde/i.test(text)
    ? 'Relevo registrado tarde'
    : /sin cobertura/i.test(text)
      ? 'Puesto sin cobertura'
    : input.shiftClosed === true || /no realizado|cerró sin relevo/i.test(text)
      ? 'Cerró sin relevo'
      : 'Sigue sin registro';
  return {category: 'Consigna', type: 'Relevo', subtype: '', cumplimiento: 'Tardío', moment};
}

/**
 * Subtipo de un incumplimiento: el backend no manda un campo de subtipo, pero sí el hecho concreto del caso.
 * Patrulla y consigna traen en `detail` qué se omitió (la ronda o la consigna con su motivo), y el relevo trae
 * en `title` el estado del relevo. Se usa ese hecho tal como llega, sin inventar categorías.
 */
function nonComplianceSubtype(kind: string, title: string | undefined, detail: string | undefined): string {
  const text = (detail ?? '').trim();
  if (kind === 'PATRULLA' || kind === 'PATRULLA_INCOMPLETA') {
    const round = text.match(/patrulla\s+"([^"]+)"/i);
    if (round) return `${round[1]} · ${kind === 'PATRULLA' ? 'no ejecutada' : 'incompleta'}`;
  }
  if (kind === 'CONSIGNA') {
    const consignment = text.match(/consigna\s+([^·]+?)\s*·\s*([^·]+?)(?:\s*·\s*(.+))?$/i);
    if (consignment) return `${consignment[2].trim()}${consignment[3] ? ` · ${consignment[3].trim()}` : ''}`;
  }
  return (title ?? '').trim();
}

export function nonComplianceTaxonomy(kind: string, label?: string, title?: string, detail?: string, shiftClosed?: boolean): TrayClass {
  if (kind === 'RELEVO') return reliefClass({title, label, shiftClosed});
  if (kind === 'PATRULLA' || kind === 'PATRULLA_INCOMPLETA') {
    const omitted = kind === 'PATRULLA' || /omitida|no ejecutada|ningún hito/i.test(`${title ?? ''} ${label ?? ''} ${detail ?? ''}`);
    return {category: 'Consigna', type: 'Patrulla', subtype: nonComplianceSubtype(kind, title, detail), cumplimiento: omitted ? 'Omitida' : 'Parcial', moment: title || label || ''};
  }
  if (kind === 'CONSIGNA') return {category: 'Consigna', type: 'Consigna ad hoc', subtype: nonComplianceSubtype(kind, title, detail), cumplimiento: 'Omitida', moment: title || label || ''};
  return {category: 'Consigna', type: label || 'Sin clasificar', subtype: '', cumplimiento: '', moment: ''};
}

function consignaIncidentTaxonomy(input: {reliefLabel?: string; incidentType?: string; subcategory?: string; title?: string; category?: string; shiftClosed?: boolean}): TrayClass {
  const relief = reliefClass({title: input.title, label: `${input.reliefLabel ?? ''} ${input.incidentType ?? ''}`, shiftClosed: input.shiftClosed});
  if (/registrado tarde|registrado fuera de hora|relevo tardío|asignación tardía|no realizado|no registrado|sigue sin registro|cerró sin relevo|asignado fuera de hora/i.test(`${input.title ?? ''} ${input.reliefLabel ?? ''} ${input.incidentType ?? ''}`)) return relief;
  const kind = input.incidentType ?? '';
  if (kind === 'Patrulla incompleta') return {category: 'Incidente', type: 'Patrulla', subtype: '', cumplimiento: 'Parcial', moment: input.title || kind};
  if (kind === 'Patrulla no ejecutada') return {category: 'Incidente', type: 'Patrulla', subtype: '', cumplimiento: 'Omitida', moment: input.title || kind};
  if (kind === 'Falta de cumplimiento de consignas') return {category: 'Incidente', type: 'Consigna ad hoc', subtype: '', cumplimiento: 'Omitida', moment: input.title || kind};
  if (kind === 'Bitácora incompleta' || kind === 'Control de acceso incorrecto') return {category: 'Incidente', type: 'Bitácora', subtype: kind === 'Control de acceso incorrecto' ? 'Observación de evidencia' : '', cumplimiento: '', moment: input.title || kind};
  if (kind === 'Falta de notificación / comunicación') return {category: 'Incidente', type: 'Relevo', subtype: 'Observación de evidencia', cumplimiento: '', moment: input.title || 'Evidencia rechazada'};
  return {
    category: 'Incidente',
    type: AREA[input.category ?? ''] || input.category || 'Sin clasificar',
    subtype: input.incidentType || input.subcategory || '',
    cumplimiento: '',
    moment: input.title || '',
  };
}

export function reportTaxonomy(reportType: 'INCIDENT' | 'FINDING' | 'VULNERABILITY', category?: string, subcategory?: string, title?: string): TrayClass {
  if (reportType === 'INCIDENT') return incidentTaxonomy({category, subcategory, incidentType: subcategory, title});
  const known = reportType === 'VULNERABILITY' ? TYPES_BY_CATEGORY.Vulnerabilidad : TYPES_BY_CATEGORY.Hallazgo;
  const type = named(category, known) || category || 'Sin clasificar';
  return {category: reportType === 'VULNERABILITY' ? 'Vulnerabilidad' : 'Hallazgo', type, subtype: subcategory || '', cumplimiento: '', moment: title || ''};
}

export function alarmTaxonomy(sourceType?: string): TrayClass {
  return {category: 'Incidente', type: 'Alarma', subtype: sourceType === 'DURESS' ? 'Código de coacción' : 'Botón de pánico', cumplimiento: '', moment: ''};
}

/** Excepción ya evaluada por VISINT. La evidencia queda en el título y en Ver. */
export function visintTaxonomy(module: string, passedCheckpoints?: number, title?: string): TrayClass {
  if (module === 'RELEVO') return {category: 'Consigna', type: 'Relevo', subtype: 'Observación de evidencia', cumplimiento: '', moment: title || 'Evidencia rechazada'};
  if (module === 'BITACORA') return {category: 'Consigna', type: 'Bitácora', subtype: 'Observación de evidencia', cumplimiento: '', moment: title || ''};
  if (module === 'PATRULLA') return {category: 'Consigna', type: 'Patrulla', subtype: '', cumplimiento: (passedCheckpoints ?? 0) > 0 ? 'Observada' : 'Rechazada', moment: title || ''};
  if (module === 'CONSIGNA') return {category: 'Consigna', type: 'Consigna ad hoc', subtype: '', cumplimiento: 'Rechazada', moment: title || ''};
  return {category: 'Consigna', type: module || 'Sin clasificar', subtype: '', cumplimiento: '', moment: title || ''};
}

/**
 * Incidente notificado (Novedad). Cuando nace de una consigna (relevo, patrulla, bitácora o consigna), es un Incidente de
 * Servicio («novedades de la operación de guardianía»): el tipo de consigna y su momento quedan como subtipo.
 */
export function incidentTaxonomy(input: {reliefLabel?: string; incidentType?: string; subcategory?: string; title?: string; category?: string; shiftClosed?: boolean}): TrayClass {
  const base = consignaIncidentTaxonomy(input);
  if (!(TYPES_BY_CATEGORY.Consigna as readonly string[]).includes(base.type)) return base;
  const detail = [base.type, base.subtype || (base.type === 'Relevo' ? base.moment : '')].filter(Boolean).join(' · ');
  return {category: 'Incidente', type: 'Servicio', subtype: detail, cumplimiento: '', moment: base.moment};
}
