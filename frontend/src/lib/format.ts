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
