import {useEffect,useState} from 'react';
import {api,type PositionDraw} from '../../../api';

type PointRef={id:string;name:string};

const when=(iso:string)=>new Date(iso).toLocaleString('es-EC',{day:'2-digit',month:'short',hour:'2-digit',minute:'2-digit'});

/**
 * Resultado del sorteo de puestos del plan, solo lectura. No hay botón para sortear, repetir ni deshacer:
 * el sorteo lo ejecuta el sistema antes de cada relevo. Si el plan no tiene sorteos, no ocupa espacio.
 */
export function PositionDrawResults({planId,planStatus,points,refreshKey}:{planId:string|undefined;planStatus:string|undefined;points:PointRef[];refreshKey:number}){
  const [draws,setDraws]=useState<PositionDraw[]>([]);
  useEffect(()=>{
    if(!planId||(planStatus!=='PUBLISHED'&&planStatus!=='CLOSED')){setDraws([]);return}
    let alive=true;
    api.positionDrawsByPlan(planId).then(list=>{if(alive)setDraws(list)}).catch(()=>{if(alive)setDraws([])});
    return()=>{alive=false};
  },[planId,planStatus,refreshKey]);

  if(!draws.length)return null;
  const pointName=(id:string)=>points.find(p=>p.id===id)?.name??'Punto';
  const applied=draws.filter(d=>d.status==='APPLIED');
  return <details className="assignment-message notice position-draw-results" style={{margin:'8px 0'}}>
    <summary>Sorteo de puestos · {applied.length} {applied.length===1?'relevo sorteado':'relevos sorteados'}{draws.length>applied.length?` · ${draws.length-applied.length} sin sorteo`:''}</summary>
    <div style={{display:'grid',gap:12,marginTop:8}}>
      {draws.map(draw=><section key={draw.id} aria-label={`Sorteo ${pointName(draw.pointId)} ${draw.relevoKey}`}>
        <strong>{pointName(draw.pointId)}</strong> · relevo {when(draw.relevoStartsAt)}
        {draw.status==='APPLIED'
          ?<small> · sorteado {when(draw.executedAt)}</small>
          :<small> · no se sorteó, se conservó la planificación ({draw.reason??'sin motivo'})</small>}
        {draw.entries.length>0&&<ul style={{margin:'4px 0 0',paddingLeft:18}}>
          {draw.entries.map(e=><li key={e.assignmentId}>
            {e.employeeName}: {e.fromPostName??'—'} → <strong>{e.toPostName??'—'}</strong>{e.keptPost?' (conservó su puesto)':''}
          </li>)}
        </ul>}
      </section>)}
    </div>
  </details>;
}
