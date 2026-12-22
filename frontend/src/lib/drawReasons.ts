/** Textos de los motivos que registra el sorteo de puestos (PositionDrawService). */
const RUN:Record<string,string>={
  SIN_ASIGNACIONES:'no hay al menos dos puestos con el mismo tipo de turno cubiertos cada uno por una sola persona, no hay nada que intercambiar',
  SIN_DISTRIBUCION_VALIDA:'ningún reparto cumple las reglas de horarios, descansos y disponibilidad con todos los agentes en un puesto distinto al asignado',
  PLAN_NO_PUBLICADO:'el plan de la semana no estaba publicado',
};
const OMISSION:Record<string,string>={
  PUESTO_NO_VIGENTE:'el puesto o su punto está inactivo o ya no es del mismo cliente y Compañía',
  SIN_TURNO:'no tenía turno ese día',
  SIN_PUESTO_COMPATIBLE:'ningún otro puesto del sorteo tenía ese turno',
  SIN_AGENTE:'no tenía agente asignado',
  VARIOS_AGENTES:'lo cubrían varios agentes',
  AGENTE_EN_VARIOS_TURNOS:'su agente cubría más de un puesto o turno del sorteo',
  SIN_CONTRAPARTE:'los demás puestos con ese turno no tenían un agente para intercambiar',
  SIN_REPARTO_VALIDO:'ningún reparto cumplía las reglas de horarios, descansos y disponibilidad',
  YA_SORTEADO:'otro sorteo ya había repartido ese turno',
  TURNO_CERRADO:'el turno ya no se podía modificar',
};
export const runReason=(code:string)=>RUN[code.trim()]??'no fue posible repartir a los agentes';
export const omissionReason=(code:string)=>OMISSION[code]??'no se pudo intercambiar';
