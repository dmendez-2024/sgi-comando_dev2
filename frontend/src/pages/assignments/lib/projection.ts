import type {AssignmentHorizonPublishResult,AssignmentProjectionResult} from '../../../api';
import {formatDate} from './dates';

const plural=(n:number,one:string,many:string)=>`${n} ${n===1?one:many}`;

/** Resumen de la proyección a 56 días para el aviso de «Borrador guardado». Vacío si no hubo filas editadas que proyectar. */
export function projectionSummary(p:AssignmentProjectionResult):string{
  if(!p.rows&&!p.skipped.length)return '';
  const parts:string[]=[];
  if(p.assigned)parts.push(plural(p.assigned,'turno asignado','turnos asignados'));
  if(p.removed)parts.push(plural(p.removed,'turno vaciado','turnos vaciados'));
  const done=parts.length?parts.join(' y '):'sin cambios';
  return ` Proyección hasta el ${formatDate(p.to)}: ${done}. Los cambios quedan en Borrador hasta Publicar.`;
}

/** Detalle de lo que no se pudo proyectar: filas sin rotación y celdas que quedaron vacías con su motivo. */
export function projectionProblems(p:AssignmentProjectionResult):string{
  const lines:string[]=[];
  for(const s of p.skipped)lines.push(`${s.row}: ${s.reason}.`);
  if(p.failed)lines.push(`${plural(p.failed,'turno no se pudo','turnos no se pudieron')} proyectar y ${p.failed===1?'quedó vacío':'quedaron vacíos'}:`);
  for(const x of p.problems.slice(0,5))lines.push(`${formatDate(x.date)} · ${x.row}${x.employeeName?` · ${x.employeeName}`:''}: ${x.message}`);
  if(p.problems.length>5)lines.push(`…y ${p.problems.length-5} más.`);
  return lines.join('\n');
}

/** Aviso de «Publicar»: semanas publicadas hasta el día 56 y cobertura total. */
export function horizonSummary(r:AssignmentHorizonPublishResult):string{
  const published=r.weeks.filter(w=>w.result==='PUBLISHED');
  const required=published.reduce((n,w)=>n+w.requiredShifts,0),assigned=published.reduce((n,w)=>n+w.assignedShifts,0);
  const head=published.length?`Publicado hasta el ${formatDate(r.to)}: ${plural(published.length,'semana','semanas')}, ${assigned}/${required} turnos cubiertos.`
    :`No había cambios que publicar hasta el ${formatDate(r.to)}.`;
  const p=r.projection,changed=p.assigned+p.removed;
  return changed?`${head} La proyección asignó ${p.assigned} y vació ${p.removed} turnos.`:head;
}

/** Semanas que no se publicaron, filas sin rotación y celdas que quedaron vacías con su motivo. */
export function horizonProblems(r:AssignmentHorizonPublishResult):string{
  const lines:string[]=[];
  for(const w of r.weeks.filter(x=>x.result==='ERROR'))lines.push(`Semana del ${formatDate(w.weekStart)} no se publicó: ${w.error??'error desconocido'}`);
  for(const s of r.projection.skipped)lines.push(`${s.row}: ${s.reason}.`);
  if(r.problems.length)lines.push(`${plural(r.problems.length,'turno quedó vacío','turnos quedaron vacíos')} con su motivo:`);
  for(const x of r.problems.slice(0,5))lines.push(`${x.date?formatDate(x.date):''} · ${x.row}${x.employeeName?` · ${x.employeeName}`:''}: ${x.message}`);
  if(r.problems.length>5)lines.push(`…y ${r.problems.length-5} más.`);
  return lines.join('\n');
}
