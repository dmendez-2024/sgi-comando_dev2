/** Taxonomía de la bandeja: Categoría → Tipo → Subtipo. Novedades es la bandeja, no una categoría. */

export const TAXONOMY_CATEGORIES = ['Incidente', 'Vulnerabilidad', 'Hallazgo'] as const;
export type TaxonomyCategory = (typeof TAXONOMY_CATEGORIES)[number];

export const CUMPLIMIENTO_VALUES = [
  'Sigue sin registro',
  'Cerró sin relevo',
  'Tardío',
  'Omitida',
  'Parcial',
  'Observada',
  'Rechazada',
  'Pendiente VISINT',
  'Cumplida',
  'No aplica',
] as const;
export type Cumplimiento = (typeof CUMPLIMIENTO_VALUES)[number];

export type TraySource = 'CONSIGNAS' | 'NOVEDADES' | 'ALARMAS' | 'VISINT' | 'SANCIONES';

/** Fuentes de cada categoría. Las alarmas viven dentro de Incidente. La sanción no entra en esta jerarquía. */
export const CATEGORY_SOURCES: Record<TaxonomyCategory, TraySource[]> = {
  Incidente: ['NOVEDADES', 'CONSIGNAS', 'VISINT', 'ALARMAS'],
  Vulnerabilidad: ['NOVEDADES'],
  Hallazgo: ['NOVEDADES'],
};

export const TYPES_BY_CATEGORY: Record<TaxonomyCategory, readonly string[]> = {
  Incidente: ['Alarma', 'Relevo', 'Patrulla', 'Consigna', 'Consigna ad hoc', 'Bitácora', 'Servicio', 'Seguridad', 'Administrativo'],
  Vulnerabilidad: ['Acceso', 'Perímetro', 'Interno'],
  Hallazgo: ['Orden', 'Limpieza', 'Mantenimiento', 'Estacionamiento', 'Componentes de seguridad'],
};

export const SUBTYPES_BY_TYPE: Record<string, readonly string[]> = {
  Alarma: ['Botón de pánico', 'Código de coacción', 'Seg. electrónica', 'Analítica de video'],
  Relevo: ['Observación de evidencia'],
  Bitácora: ['Observación de evidencia'],
};

const PATROL_SCALE: readonly Cumplimiento[] = ['Omitida', 'Parcial', 'Observada', 'Rechazada', 'Pendiente VISINT', 'Cumplida'];

export const CUMPLIMIENTO_BY_TYPE: Record<string, readonly Cumplimiento[]> = {
  Relevo: ['Sigue sin registro', 'Cerró sin relevo', 'Tardío'],
  Patrulla: PATROL_SCALE,
  Consigna: PATROL_SCALE,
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
    case 'Sigue sin registro':
    case 'Pendiente VISINT': return 'info';
    case 'Tardío':
    case 'Parcial': return 'warning';
    case 'Observada': return 'accent';
    case 'Cerró sin relevo':
    case 'Omitida':
    case 'Rechazada': return 'danger';
    case 'Cumplida': return 'success';
    default: return 'neutral';
  }
}

/** Momento del relevo. El cumplimiento oficial y el contexto van separados. */
export function reliefClass(input: {title?: string; label?: string; shiftClosed?: boolean}): TrayClass {
  const text = `${input.title ?? ''} ${input.label ?? ''}`;
  const assignedLate = /asignado fuera de hora/i.test(text);
  if (/registrado fuera de hora|registrado tarde/i.test(text)) {
    return {category: 'Incidente', type: 'Relevo', subtype: '', cumplimiento: 'Tardío', moment: assignedLate ? 'Relevo registrado tarde · Asignado fuera de hora' : 'Relevo registrado tarde'};
  }
  const closed = input.shiftClosed === true || /no realizado|cerró sin relevo/i.test(text);
  const cumplimiento: Cumplimiento = closed ? 'Cerró sin relevo' : 'Sigue sin registro';
  return {category: 'Incidente', type: 'Relevo', subtype: '', cumplimiento, moment: assignedLate ? `${cumplimiento} · Asignado fuera de hora` : cumplimiento};
}

export function nonComplianceTaxonomy(kind: string, label?: string, title?: string, detail?: string, shiftClosed?: boolean): TrayClass {
  if (kind === 'RELEVO') return reliefClass({title, label, shiftClosed});
  if (kind === 'PATRULLA' || kind === 'PATRULLA_INCOMPLETA') {
    const omitted = kind === 'PATRULLA' || /omitida|no ejecutada|ningún hito/i.test(`${title ?? ''} ${label ?? ''} ${detail ?? ''}`);
    return {category: 'Incidente', type: 'Patrulla', subtype: '', cumplimiento: omitted ? 'Omitida' : 'Parcial', moment: title || label || ''};
  }
  if (kind === 'CONSIGNA') return {category: 'Incidente', type: 'Consigna', subtype: '', cumplimiento: 'Omitida', moment: title || label || ''};
  return {category: 'Incidente', type: label || 'Sin clasificar', subtype: '', cumplimiento: '', moment: ''};
}

export function incidentTaxonomy(input: {reliefLabel?: string; incidentType?: string; subcategory?: string; title?: string; category?: string; shiftClosed?: boolean}): TrayClass {
  const relief = reliefClass({title: input.title, label: `${input.reliefLabel ?? ''} ${input.incidentType ?? ''}`, shiftClosed: input.shiftClosed});
  if (/registrado tarde|registrado fuera de hora|relevo tardío|no realizado|no registrado|sigue sin registro|cerró sin relevo|asignado fuera de hora/i.test(`${input.title ?? ''} ${input.reliefLabel ?? ''} ${input.incidentType ?? ''}`)) return relief;
  const kind = input.incidentType ?? '';
  if (kind === 'Patrulla incompleta') return {category: 'Incidente', type: 'Patrulla', subtype: '', cumplimiento: 'Parcial', moment: input.title || kind};
  if (kind === 'Patrulla no ejecutada') return {category: 'Incidente', type: 'Patrulla', subtype: '', cumplimiento: 'Omitida', moment: input.title || kind};
  if (kind === 'Falta de cumplimiento de consignas') return {category: 'Incidente', type: 'Consigna', subtype: '', cumplimiento: 'Omitida', moment: input.title || kind};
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
  return {category: 'Incidente', type: 'Alarma', subtype: sourceType === 'DURESS' ? 'Código de coacción' : 'Botón de pánico', cumplimiento: 'No aplica', moment: ''};
}

/** Excepción ya evaluada por VISINT. La evidencia queda en el título y en Ver. */
export function visintTaxonomy(module: string, passedCheckpoints?: number, title?: string): TrayClass {
  if (module === 'RELEVO') return {category: 'Incidente', type: 'Relevo', subtype: 'Observación de evidencia', cumplimiento: '', moment: title || 'Evidencia rechazada'};
  if (module === 'BITACORA') return {category: 'Incidente', type: 'Bitácora', subtype: 'Observación de evidencia', cumplimiento: '', moment: title || ''};
  if (module === 'PATRULLA') return {category: 'Incidente', type: 'Patrulla', subtype: '', cumplimiento: (passedCheckpoints ?? 0) > 0 ? 'Observada' : 'Rechazada', moment: title || ''};
  if (module === 'CONSIGNA') return {category: 'Incidente', type: 'Consigna', subtype: '', cumplimiento: 'Rechazada', moment: title || ''};
  return {category: 'Incidente', type: module || 'Sin clasificar', subtype: '', cumplimiento: '', moment: title || ''};
}
