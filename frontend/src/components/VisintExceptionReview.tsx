import {useState} from 'react';
import {AlertTriangle, CheckCircle2, Gavel, ScanFace, XCircle} from 'lucide-react';
import {api} from '../api';

/** Ejecución que VISINT evaluó como "no cumple" el umbral (GET /api/visint/exceptions). */
export type VisintException={
  reviewId:string;executionId:string;module:string;validationType:'SITE'|'FACE'|'CREDENTIAL';groupName:string|null;taskName:string|null;
  employeeName:string|null;executedAt:string;reviewedAt:string;companyId:string;companyName:string|null;companyCode:string|null;
  clientName:string|null;city:string|null;pointName:string|null;postName:string|null;findings:string|null;reasonCode:string|null;
  matchScore:number|null;matchThreshold:number;simulated:boolean;status:string;
  monitorDecision:'CONFIRMED'|'DISMISSED'|null;monitorComment:string|null;monitorBy:string|null;monitorAt:string|null;
  pointId:string;postId:string;employeeId:string;
};

/** Incidente de Consola que se generó desde la excepción para aplicar la sanción (opción "¿Genera sanción?"). */
export type VisintSanctionIncident={id:string;code:string;status:string;sanction:boolean};

export const moduleLabel=(value:string)=>({PATRULLA:'Patrulla',CONSIGNA:'Consigna',BITACORA:'Bitácora',RELEVO:'Relevo'} as Record<string,string>)[value]??value;
const pct=(value:number|null)=>value==null?'—':`${Math.round(value*100)} %`;
const fmt=(value:string|null)=>value?new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value)):'—';

/** Detalle de VISINT y decisión del monitorista: confirmar que no cumple (acción correctiva) o descartar la alerta (sí cumple). */
export function VisintExceptionReview({item,canDecide,onDecided,sanctionIncident,onGenerateSanction,onOpenIncident}:{
  item:VisintException;canDecide:boolean;onDecided:(updated:VisintException)=>void;
  sanctionIncident?:VisintSanctionIncident|null;onGenerateSanction?:()=>void;onOpenIncident?:(id:string)=>void;
}){
  const [comment,setComment]=useState('');
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const pending=!item.monitorDecision;

  async function decide(decision:'CONFIRMED'|'DISMISSED'){
    if(!comment.trim()){setError(decision==='CONFIRMED'?'Describa la acción correctiva para confirmar que no cumple.':'Indique por qué la ejecución sí cumple para descartar la alerta.');return}
    setBusy(true);setError('');
    try{onDecided(await api.decideVisintException(item.reviewId,decision,comment.trim()) as VisintException);setComment('')}
    catch(e){
      const body=(e as {body?:string})?.body;
      let message='No fue posible registrar la revisión.';
      if(body){try{message=JSON.parse(body).message||message}catch{message=body}}
      setError(message);
    }finally{setBusy(false)}
  }

  return <section className="csl-view-note csl-visint-review">
    <h4><ScanFace size={15}/>Resultado de VISINT</h4>
    <dl className="csl-visint-grid">
      <div><dt>Validación</dt><dd>{item.validationType==='FACE'?'Rostro del agente':item.validationType==='CREDENTIAL'?'Credencial':'Foto del lugar vs. foto estándar'}</dd></div>
      <div><dt>Coincidencia</dt><dd className="bad">{pct(item.matchScore)}</dd></div>
      <div><dt>Umbral exigido</dt><dd>{pct(item.matchThreshold)}</dd></div>
      <div><dt>Código</dt><dd>{item.reasonCode??'—'}{item.simulated?' · simulado':''}</dd></div>
      <div><dt>Ejecutado</dt><dd>{fmt(item.executedAt)}</dd></div>
      <div><dt>Evaluado</dt><dd>{fmt(item.reviewedAt)}</dd></div>
    </dl>
    {pending?<>
      <h4>Revisión del monitorista</h4>
      {canDecide?<>
        <textarea value={comment} maxLength={1000} disabled={busy} onChange={e=>{setComment(e.target.value);setError('')}}
          placeholder="Acción correctiva (si confirma que no cumple) o motivo (si la ejecución sí cumple)…"/>
        {error&&<p className="csl-visint-error"><AlertTriangle size={14}/>{error}</p>}
        <div className="csl-visint-actions">
          <button type="button" className="dismiss" disabled={busy} onClick={()=>void decide('DISMISSED')}><XCircle size={15}/>Sí cumple · descartar alerta</button>
          <button type="button" className="confirm" disabled={busy} onClick={()=>void decide('CONFIRMED')}><CheckCircle2 size={15}/>Confirmar que no cumple</button>
        </div>
      </>:<p>Pendiente de revisión del monitorista.</p>}
    </>:<>
      <h4>Revisión del monitorista</h4>
      <p><strong>{item.monitorDecision==='CONFIRMED'?'No cumple (confirmado)':'Sí cumple (alerta descartada)'}</strong> · {item.monitorBy} · {fmt(item.monitorAt)}</p>
      <p>{item.monitorComment}</p>
      {item.monitorDecision==='CONFIRMED'&&<>
        <h4>Sanción</h4>
        {sanctionIncident
          ?<p>Se notificó el incidente <strong>{sanctionIncident.code}</strong> ({sanctionIncident.status==='FINALIZED'?'finalizado':'borrador'}){sanctionIncident.sanction?' con sanción':' sin sanción'}.
            {onOpenIncident&&<button type="button" className="csl-visint-link" onClick={()=>onOpenIncident(sanctionIncident.id)}>Abrir incidente</button>}</p>
          :canDecide&&onGenerateSanction
            ?<div className="csl-visint-actions start"><p>Si corresponde sancionar al agente, se notifica un incidente con la opción «¿Genera sanción?».</p>
              <button type="button" className="confirm" onClick={onGenerateSanction}><Gavel size={15}/>Generar sanción</button></div>
            :<p>Sin sanción registrada.</p>}
      </>}
    </>}
  </section>;
}
