const dateTimeFormat = new Intl.DateTimeFormat('es-EC', {
  day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit',
});
const timeFormat = new Intl.DateTimeFormat('es-EC', {hour: '2-digit', minute: '2-digit'});
const weekdayDateFormat = new Intl.DateTimeFormat('es-EC', {weekday: 'long', day: '2-digit', month: 'short'});
const guayaquilDateFormat = new Intl.DateTimeFormat('en-US', {
  timeZone: 'America/Guayaquil', year: 'numeric', month: '2-digit', day: '2-digit',
});
const guayaquilDayMonthTimeFormat = new Intl.DateTimeFormat('es-EC', {
  timeZone: 'America/Guayaquil', day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit',
});
const guayaquilTimeFormat = new Intl.DateTimeFormat('es-EC', {timeZone: 'America/Guayaquil', hour: '2-digit', minute: '2-digit'});
const dayMonthShortYearFormat = new Intl.DateTimeFormat('es-EC', {day: '2-digit', month: 'short', year: 'numeric'});
const guayaquilMediumDateTimeFormat = new Intl.DateTimeFormat('es-EC', {timeZone: 'America/Guayaquil', dateStyle: 'medium', timeStyle: 'short'});
const bogotaShortDateTimeFormat = new Intl.DateTimeFormat('es-CO', {dateStyle: 'short', timeStyle: 'short', timeZone: 'America/Bogota'});
const guayaquilClockFormat = new Intl.DateTimeFormat('en-GB', {timeZone: 'America/Guayaquil', hour: '2-digit', minute: '2-digit', hourCycle: 'h23'});
const shortDateTimeFormat = new Intl.DateTimeFormat('es-EC', {day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit'});
const numericDateFormat = new Intl.DateTimeFormat('es-EC', {day: '2-digit', month: '2-digit', year: 'numeric'});
const guayaquilDateTimeFormat = new Intl.DateTimeFormat('es-EC', {timeZone: 'America/Guayaquil', day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false});
const numberFormat = new Intl.NumberFormat('es-EC');
const oneDecimalFormat = new Intl.NumberFormat('es-EC', {minimumFractionDigits: 1, maximumFractionDigits: 1});

function keepTogether(value: string) {
  return value.replace(/\s/g, '\u00a0');
}

export function formatDateTime(value: string, {keepTimeTogether = true} = {}) {
  const date = new Date(value);
  if (!keepTimeTogether) return dateTimeFormat.format(date);

  const parts = dateTimeFormat.formatToParts(date);
  const hourIndex = parts.findIndex(part => part.type === 'hour');
  return parts.map((part, index) => index >= hourIndex ? keepTogether(part.value) : part.value).join('');
}

export function formatTime(value: string) {
  return keepTogether(timeFormat.format(new Date(value)));
}

export function formatWeekdayDate(value: string) {
  return weekdayDateFormat.format(new Date(value));
}

/** Fecha civil del navegador para filtros que reciben YYYY-MM-DD. */
export function toLocalDateKey(date: Date) {
  const year = String(date.getFullYear()).padStart(4, '0');
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

/** Fecha operativa en Ecuador continental, independiente de la zona del navegador. */
export function toGuayaquilDateKey(date: Date) {
  const parts = Object.fromEntries(guayaquilDateFormat.formatToParts(date).map(part => [part.type, part.value]));
  return `${parts.year}-${parts.month}-${parts.day}`;
}

export function formatNumber(value: number) {
  return numberFormat.format(value);
}

export function formatOneDecimal(value: number) {
  return oneDecimalFormat.format(Number(value.toFixed(1)));
}

/** Recibe un porcentaje ya calculado, por ejemplo 12.5 para 12,5%. */
export function formatPercent(value: number) {
  const rounded = Number(value.toFixed(1));
  return `${formatNumber(rounded === 0 ? 0 : rounded)}%`;
}

/** Día, mes y hora en la zona operativa (Ecuador continental), p. ej. 27/11, 14:05. */
export function formatGuayaquilDayMonthTime(date: Date) {
  return guayaquilDayMonthTimeFormat.format(date);
}

/** Hora en la zona operativa (Ecuador continental). */
export function formatGuayaquilTime(date: Date) {
  return guayaquilTimeFormat.format(date);
}

/** Día, mes abreviado y año con el mes en mayúscula inicial, p. ej. 05 Nov 2026. */
/** Día, mes abreviado y año, p. ej. 05 nov 2026. */
export function formatShortDate(date: Date) {
  return dayMonthShortYearFormat.format(date);
}

export function formatDayMonthShortYear(date: Date) {
  return formatShortDate(date).replace(/\b([a-záéíóúñ])/u, letter => letter.toUpperCase());
}

/** Fecha (estilo medio) y hora en la zona operativa, p. ej. 5 nov 2026, 14:05. */
export function formatGuayaquilMediumDateTime(date: Date) {
  return guayaquilMediumDateTimeFormat.format(date);
}

/** Fecha y hora cortas del módulo de Comunicación (formato y zona que ya usaba: es-CO, Bogotá). */
export function formatBogotaShortDateTime(date: Date) {
  return bogotaShortDateTimeFormat.format(date);
}

/** Redondea a `digits` decimales para cálculos y coordenadas (no es formato de presentación). */
export function roundTo(value: number, digits: number) {
  return Number(value.toFixed(digits));
}

/** Fecha y hora de pared de Ecuador continental como `Date` local (para cálculos de calendario). */
export function guayaquilWallClock(date: Date) {
  return new Date(date.toLocaleString('en-US', {timeZone: 'America/Guayaquil'}));
}

/** Minutos desde la medianoche en la hora de Ecuador continental. */
export function guayaquilMinutesOfDay(date: Date) {
  const [hour, minute] = guayaquilClockFormat.format(date).split(':').map(Number);
  return hour * 60 + minute;
}

/** Número con `digits` decimales fijos, p. ej. 12,34. */
export function formatDecimal(value: number, digits: number) {
  return new Intl.NumberFormat('es-EC', {minimumFractionDigits: digits, maximumFractionDigits: digits}).format(value);
}

/** Fecha con mes abreviado y hora, p. ej. 05 nov 2026, 14:05. */
export function formatShortDateTime(date: Date) {
  return shortDateTimeFormat.format(date);
}

/** Fecha numérica, p. ej. 05/11/2026. */
export function formatNumericDate(date: Date) {
  return numericDateFormat.format(date);
}

/** Fecha y hora de 24 h en la zona operativa, p. ej. 05/11/2026, 14:05. */
export function formatGuayaquilDateTime(date: Date) {
  return guayaquilDateTimeFormat.format(date);
}

const dateFormatters = new Map<string, Intl.DateTimeFormat>();
/** Formateador de fecha con caché: único punto donde las pantallas crean `Intl.DateTimeFormat` (regla 10). */
export function dateFormatter(locale?: string | string[], options: Intl.DateTimeFormatOptions = {}) {
  const key = `${String(locale)}|${JSON.stringify(options)}`;
  let formatter = dateFormatters.get(key);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat(locale, options);
    dateFormatters.set(key, formatter);
  }
  return formatter;
}

const numberFormatters = new Map<string, Intl.NumberFormat>();
/** Formateador de números con caché (regla 10). */
export function numberFormatter(locale?: string | string[], options: Intl.NumberFormatOptions = {}) {
  const key = `${String(locale)}|${JSON.stringify(options)}`;
  let formatter = numberFormatters.get(key);
  if (!formatter) {
    formatter = new Intl.NumberFormat(locale, options);
    numberFormatters.set(key, formatter);
  }
  return formatter;
}

/** Equivale a `value.toLocaleString` / `toLocaleDateString` / `toLocaleTimeString` (fechas y números). */
export function localeString(value: Date | number, kind: 'datetime' | 'date' | 'time', locale?: string | string[], options?: Intl.DateTimeFormatOptions) {
  if (typeof value === 'number') return value.toLocaleString(locale, options as Intl.NumberFormatOptions);
  if (kind === 'date') return value.toLocaleDateString(locale, options);
  if (kind === 'time') return value.toLocaleTimeString(locale, options);
  return value.toLocaleString(locale, options);
}

/** Igual que `value.toFixed(digits)`: punto decimal fijo para valores técnicos (umbrales, coordenadas). */
export function toFixedDigits(value: number, digits: number) {
  return value.toFixed(digits);
}

/** Fecha de operación para la barra superior, p. ej. «Miércoles, 16 de diciembre de 2026», en la zona de la instancia. */
export function formatOperationDate(date: Date, timeZone = 'America/Guayaquil') {
  let text: string;
  try {
    text = new Intl.DateTimeFormat('es-EC', {timeZone, weekday: 'long', day: 'numeric', month: 'long', year: 'numeric'}).format(date);
  } catch {
    text = new Intl.DateTimeFormat('es-EC', {timeZone: 'America/Guayaquil', weekday: 'long', day: 'numeric', month: 'long', year: 'numeric'}).format(date);
  }
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/** PH recibido de SMC: conserva los tres decimales y distingue cero de ausencia. */
export function formatSkillPh(value:number|null|undefined) {
  return value==null||!Number.isFinite(value)?'—':value.toLocaleString('es-EC',{maximumFractionDigits:3});
}
export function skillSourceText(source?:{cutoffDate?:string;periodId?:string}|null) {
  return source?`Fuente: SMC · Corte: ${source.cutoffDate??'—'} · Período: ${source.periodId??'—'}`:'Sin puntajes recibidos de SMC.';
}
export function compatibilityStatusText(status?:string) {
  return status==='MISSING_SMC'?'IC no calculable: faltan los puntajes de SMC.':status==='MISSING_POST_CONFIG'?'IC no calculable: falta completar la configuración del puesto.':status==='NOT_APPLICABLE'?'IC no aplica a puestos de coordinación.':'Comparación actual con los requisitos configurados del puesto.';
}
