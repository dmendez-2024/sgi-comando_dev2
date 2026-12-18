const DAY = 86400000;
const startOfDay = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
const shortDate = (d: Date) => d.toLocaleDateString('es-EC', {day: 'numeric', month: 'short'}).replace(/\./g, '');

export type TimelineCase = {code: string; at: string | null};
export type Timeline = {
  slots: ('case' | 'now' | null)[]; labels: string[]; tips: string[]; range: string;
  /** Días con al menos un caso previo (el del caso actual cuenta si comparte día). */
  caseDays: number;
  /** Casos previos por día, en el mismo orden que slots: la suma es el total de la lista. */
  dayCounts: number[];
};

/**
 * Línea de tiempo de la reincidencia: un punto por día desde el día del límite inicial (from) hasta el día del caso actual
 * (to), ambos incluidos. Así un antecedente en el límite inicial queda en su propio día y dentro del rango, en vez de correrse
 * al día siguiente (QA11). Varios casos del mismo día comparten un punto; el rango dice cuántos casos hay en cuántos días.
 */
export function recurrenceTimeline(from: string, to: string, cases: readonly TimelineCase[]): Timeline {
  const end = startOfDay(new Date(to)), start = Math.min(startOfDay(new Date(from)), end);
  const n = Math.round((end - start) / DAY) + 1;
  const slots: ('case' | 'now' | null)[] = Array.from({length: n}, () => null);
  const labels: string[] = Array.from({length: n}, () => '');
  const tips: string[] = Array.from({length: n}, () => '');
  const dayCounts: number[] = Array.from({length: n}, () => 0);
  let dated = 0;
  for (const c of cases) {
    if (!c.at) continue;
    dated++;
    const idx = Math.max(0, Math.min(n - 1, Math.round((startOfDay(new Date(c.at)) - start) / DAY)));
    dayCounts[idx]++;
    // Un caso previo del mismo día que el actual comparte el último punto («Actual»).
    if (idx === n - 1) continue;
    slots[idx] = 'case'; labels[idx] = String(new Date(c.at).getDate());
    tips[idx] = tips[idx] ? `${tips[idx]}, ${c.code}` : `${shortDate(new Date(c.at))}: ${c.code}`;
  }
  const caseDays = dayCounts.filter(x => x > 0).length;
  slots[n - 1] = 'now'; labels[n - 1] = 'Actual'; tips[n - 1] = dayCounts[n - 1] ? `Este caso y ${dayCounts[n - 1]} previo(s) del mismo día` : 'Este caso';
  // Una etiqueta que no cabe junto a otra se omite (el punto sigue marcado): números de ~14 px y «Actual» de ~44 px sobre ~400 px de eje.
  const col = 400 / n, numGap = Math.ceil(14 / col), nowGap = Math.ceil(46 / col);
  let last = -Infinity;
  for (let i = 0; i < n - 1; i++) {
    if (!labels[i]) continue;
    if (i >= n - 1 - nowGap || i - last < numGap) labels[i] = ''; else last = i;
  }
  // Varios casos el mismo día comparten un punto: se dice cuántos casos y en cuántos días, para que cuadre con el contador.
  const spread = dated > caseDays ? `${dated} casos en ${caseDays} días · ` : '';
  return {slots, labels, tips, range: `${spread}${shortDate(new Date(start))} – ${shortDate(new Date(end))}`, caseDays, dayCounts};
}
