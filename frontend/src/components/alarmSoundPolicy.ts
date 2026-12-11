/** Una alarma reconocida por cualquier monitor deja de requerir aviso acústico global. */
export function shouldSoundAlarm(alarm: {id: string; status: string}, heard: ReadonlySet<string>): boolean {
  return alarm.status === 'NEW' && !heard.has(`panic:${alarm.id}`);
}

/** Separa las constancias locales cuando distintas personas usan el mismo navegador. */
export function heardAlarmStorageKey(identity: string): string {
  return `sgi-heard-panics-v3:${identity}`;
}
