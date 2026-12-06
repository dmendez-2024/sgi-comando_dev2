import {useEffect,useState} from 'react';
import {api} from '../../../api';
import {formatDate,formatDateTime} from '../lib/dates';
import {errorMessage} from '../lib/rules';
import type {Plan} from '../types';

type Publication={version:number;active:boolean;publishedAt:string;publishedBy:string;modifiedAt?:string;modifiedBy?:string;effectiveFrom:string;reason:string};
type Snapshot={assignments?:Array<{assignmentId?:string;id?:string;employeeName?:string;employeeId?:string;actual_employee_id?:string;employee_id?:string;shiftOccurrenceId?:string;shift_occurrence_id?:string;modifiedBy?:string;assigned_by_username?:string}>;shifts?:Array<{id:string;startsAt?:string;starts_at?:string;shiftName?:string;shift_name?:string}>};
export default function PublicationHistory({plan}:{plan:Plan}){
  const [open,setOpen]=useState(false),[rows,setRows]=useState<Publication[]>([]),[error,setError]=useState(''),[snapshot,setSnapshot]=useState<Snapshot|null>(null),[selected,setSelected]=useState(0),[loading,setLoading]=useState(false);
  useEffect(()=>{setRows([]);setSnapshot(null);setSelected(0);setError('');if(!open)return;let alive=true;setLoading(true);api.assignmentPublications(plan.id).then(r=>{if(alive)setRows(r)}).catch(e=>{if(alive)setError(errorMessage(e))}).finally(()=>{if(alive)setLoading(false)});return()=>{alive=false}},[open,plan.id,plan.publicationVersion]);
  useEffect(()=>{setSnapshot(null);if(!open||!selected)return;let alive=true;setLoading(true);api.assignmentPublication(plan.id,selected).then(r=>{if(alive)setSnapshot(r)}).catch(e=>{if(alive)setError(errorMessage(e))}).finally(()=>{if(alive)setLoading(false)});return()=>{alive=false}},[open,plan.id,selected]);
  return <details className="publication-history" onToggle={e=>setOpen(e.currentTarget.open)}><summary>Publicaciones e historial · vigente V{plan.publicationVersion??0}</summary>
    {error&&<p role="alert">{error}</p>}{loading&&<p role="status">Consultando publicación…</p>}
    <div className="publication-history-scroll"><table><thead><tr><th>Versión</th><th>Publicó</th><th>Fecha de publicación</th><th>Última modificación</th><th>Aplicable desde</th><th/></tr></thead><tbody>{rows.map(r=><tr key={r.version}><td>V{r.version} · {r.active?'Vigente':'Histórica'}</td><td>{r.publishedBy}</td><td>{formatDateTime(r.publishedAt)}</td><td>{r.modifiedBy??'Sin registro previo'}{r.modifiedAt&&` · ${formatDateTime(r.modifiedAt)}`}</td><td>{formatDate(r.effectiveFrom)}</td><td><button type="button" onClick={()=>setSelected(r.version)}>Ver V{r.version}</button></td></tr>)}</tbody></table></div>
    {snapshot&&<div><p>Contenido de la publicación V{selected} · solo lectura</p><div className="publication-history-scroll"><table><thead><tr><th>Turno</th><th>Inicio</th><th>Persona publicada</th><th>Modificó</th></tr></thead><tbody>{snapshot.assignments?.map((a,i)=>{const s=snapshot.shifts?.find(s=>s.id===(a.shiftOccurrenceId??a.shift_occurrence_id));return <tr key={a.assignmentId??a.id??i}><td>{s?.shiftName??s?.shift_name??'Turno'}</td><td>{formatDateTime(s?.startsAt??s?.starts_at)}</td><td>{a.employeeName??a.employeeId??a.actual_employee_id??a.employee_id??'Sin asignar'}</td><td>{a.modifiedBy??a.assigned_by_username??'—'}</td></tr>})}</tbody></table></div></div>}
  </details>;
}
