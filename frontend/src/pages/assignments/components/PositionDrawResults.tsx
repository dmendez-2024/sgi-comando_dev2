import {useEffect,useState} from 'react';
import {Shuffle} from 'lucide-react';
import SidePanel from '../../../ui/SidePanel';
import {api,type PositionDraw} from '../../../api';
import {omissionReason,runReason} from '../../../lib/drawReasons';

type PointRef={id:string;name:string};

const when=(iso:string)=>new Date(iso).toLocaleString('es-EC',{day:'2-digit',month:'short',hour:'2-digit',minute:'2-digit'});
const hhmm=(iso:string)=>new Date(iso).toLocaleTimeString('es-EC',{hour:'2-digit',minute:'2-digit',hour12:false});
const weekday=(iso:string)=>new Date(iso).toLocaleString('es-EC',{weekday:'short',day:'2-digit',month:'short'}).replace(/[.,]/g,'');

/** "GRUPOS_SIN_SORTEO=2" → 2 */
const skippedGroups=(reason:string|null)=>Number(reason?.match(/GRUPOS_SIN_SORTEO=(\d+)/)?.[1]??0);

/**
 * Resultado del sorteo de puestos del plan, solo lectura. No hay botón para sortear, repetir ni deshacer:
 * el sorteo lo ejecuta el sistema antes de cada relevo. Si el plan no tiene sorteos, no ocupa espacio.
 */
export function PositionDrawResults({planId,planStatus,points,refreshKey}:{planId:string|undefined;planStatus:string|undefined;points:PointRef[];refreshKey:number}){
  const [draws,setDraws]=useState<PositionDraw[]>([]);
  const [open,setOpen]=useState(false);
  useEffect(()=>{
    if(!planId||(planStatus!=='PUBLISHED'&&planStatus!=='CLOSED')){setDraws([]);setOpen(false);return}
    let alive=true;
    api.positionDrawsByPlan(planId).then(list=>{if(alive)setDraws(list)}).catch(()=>{if(alive)setDraws([])});
    return()=>{alive=false};
  },[planId,planStatus,refreshKey]);

  if(!draws.length)return null;
  const pointName=(d:PositionDraw)=>d.groupName??d.pointName??points.find(p=>p.id===d.pointId)?.name??'Punto';
  const applied=draws.filter(d=>d.status==='APPLIED');
  const skipped=draws.length-applied.length;
  type Row={employeeId:string;name:string;fromPost:string;toPost:string;changed:boolean;fromDays:string;toDays:string;count:number;shift:string};
  const daysOf=(list:(string|null)[])=>[...new Set(list.filter(Boolean) as string[])].sort().map(iso=>new Date(iso).toLocaleString('es-EC',{weekday:'short',day:'2-digit'}).replace(/[.,]/g,'')).join(' · ');
  const rowsOf=(draw:PositionDraw):Row[]=>{
    const byAgent=new Map<string,PositionDraw['entries']>();
    draw.entries.forEach(e=>byAgent.set(e.employeeId,[...(byAgent.get(e.employeeId)??[]),e]));
    return [...byAgent.values()].map(list=>{
      const f=[...list].sort((a,b)=>(a.startsAt??'').localeCompare(b.startsAt??''))[0];
      // En un sorteo entre puntos el código del puesto no basta: se antepone su punto.
      const post=(name:string|null,point?:string|null)=>[draw.pointId?null:point,name??'—'].filter(Boolean).join(' · ');
      return {employeeId:f.employeeId,name:f.employeeName,fromPost:post(f.fromPostName,f.fromPointName),toPost:post(f.toPostName,f.toPointName),changed:f.fromPostId!==f.toPostId,
        fromDays:daysOf(list.map(e=>e.fromStartsAt)),toDays:daysOf(list.map(e=>e.startsAt)),count:new Set(list.map(e=>e.toShiftId)).size,
        shift:[f.shiftName,f.startsAt&&f.endsAt?`${hhmm(f.startsAt)} – ${hhmm(f.endsAt)}`:null].filter(Boolean).join(' · ')};
    }).sort((a,b)=>a.toPost.localeCompare(b.toPost)||a.name.localeCompare(b.name));
  };
  const moved=applied.reduce((n,d)=>n+rowsOf(d).filter(r=>r.changed).length,0);
  const label=skipped>0?`${skipped} sin sortear`:moved>0?`${moved} ${moved===1?'cambio':'cambios'}`:'Ver';
  return <>
    <button type="button" className={`summary-chip draw-btn${skipped>0?' warn':''}`} aria-haspopup="dialog" aria-expanded={open} aria-controls="position-draw-panel"
      title="Resultado del sorteo de puestos de la semana" onClick={()=>setOpen(true)}>
      <Shuffle size={18} aria-hidden="true"/><b>Sorteo</b><span>{label}</span>
    </button>
    {open&&<SidePanel id="position-draw-panel" mode="modal" size="lg" title="Sorteo de puestos" onClose={()=>setOpen(false)}
      description="El horario se queda en el puesto y cambia quién lo cubre. Se sortea todos los días, 75 minutos antes del primer turno.">
    <div className="pdr-card pdr-in-panel position-draw-results">
    <div className="pdr-chips pdr-panel-chips">
      {moved>0&&<span className="pdr-chip ok"><i/>{moved} {moved===1?'agente cambió de puesto':'agentes cambiaron de puesto'}</span>}
      {skipped>0&&<span className="pdr-chip warn"><i/>{skipped} sin sortear</span>}
    </div>
    <div className="pdr-body">
      {draws.map(draw=>{
        const rows=rowsOf(draw);
        const failed=skippedGroups(draw.reason);
        return <div key={draw.id} className="pdr-draw" aria-label={`Sorteo ${pointName(draw)} ${draw.relevoKey}`}>
          <div className="pdr-draw-head">
            <div><strong>{pointName(draw)}</strong><span>Día {weekday(draw.relevoStartsAt)}</span>
              <span className={`pdr-chip tiny ${draw.status==='APPLIED'?'ok':'warn'}`}>{draw.status==='APPLIED'?'Sorteada':'Sin sortear'}</span></div>
            {draw.status==='APPLIED'&&<small>Sorteo realizado el {when(draw.executedAt)}</small>}
          </div>
          {draw.status!=='APPLIED'&&<div className="pdr-note warn" role="status"><b>No se hizo sorteo este día.</b> {runReason(draw.reason??'')[0].toUpperCase()+runReason(draw.reason??'').slice(1)}. Las asignaciones quedan como las dejó el coordinador; no se movió a nadie.</div>}
          {draw.status==='APPLIED'&&failed>0&&<div className="pdr-note warn" role="status"><b>{failed} {failed===1?'grupo de agentes no se sorteó':'grupos de agentes no se sortearon'}:</b> ningún reparto cumple las reglas de horarios, descansos y disponibilidad con todos en un puesto distinto. Esos agentes quedan como los dejó el coordinador.</div>}
          {rows.length>0&&<div className="pdr-group">
            <table className="pdr-table pdr-agents">
              <thead><tr><th>Agente</th><th>Asignado por el coordinador</th><th/><th>Resultado del sorteo</th></tr></thead>
              <tbody>{rows.map(r=><tr key={r.employeeId}>
                <td className="pdr-agent"><strong>{r.name}</strong>{r.shift&&<small>{r.shift}</small>}</td>
                <td className="pdr-prev"><b>{r.fromPost}</b><small>{r.fromDays}</small></td>
                <td className="pdr-arrow">→</td>
                <td><span className={`pdr-new${r.changed?'':' same'}`}><b>{r.toPost}</b>{!r.changed&&<em>sin cambio</em>}</span><small className="pdr-days">{r.toDays} · {r.count} {r.count===1?'turno':'turnos'}</small></td>
              </tr>)}</tbody>
            </table>
          </div>}
          {!!draw.omitted?.length&&<details className="pdr-note"><summary>{draw.omitted.length===1?'1 puesto sin intercambio':`${draw.omitted.length} puestos o turnos sin intercambio`}</summary>
            <ul>{draw.omitted.map(o=><li key={`${o.postId}-${o.shift}`}><b>{[o.point,o.post,o.shift].filter(Boolean).join(' · ')}</b>: {omissionReason(o.reason)}.</li>)}</ul></details>}
        </div>})}
    </div>
    </div>
    </SidePanel>}
  </>;
}
