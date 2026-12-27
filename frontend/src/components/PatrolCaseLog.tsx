import {useEffect, useState, type ReactNode} from 'react';
import {CheckCircle2, CircleDashed, Layers, XCircle} from 'lucide-react';
import {api} from '../api';
import {CONSOLE_SOURCE_REFRESH_MS} from '../ui/timing';
import {RecordCard} from '../ui/RecordCard';
import {PatrolExecutionLog, withSentReferences, type CheckpointReview, type PatrolLogEdge} from '../pages/PatrolVisintReview';
import type {CheckpointDecision, PatrolRound, RoundCheckpoint} from './VisintExceptionReview';

type PatrolRecord={reviews:CheckpointReview[];start:PatrolLogEdge;finish:PatrolLogEdge|null};

/** La patrulla tal como la entrega Consignas: sus hitos con todas las capturas, el inicio y el cierre. */
function toPatrolRecord(item:any):PatrolRecord{
  const data=item?.data??{};
  return {
    reviews:(Array.isArray(data.checkpointReviews)?data.checkpointReviews as CheckpointReview[]:[]).map(withSentReferences),
    start:{at:data.startedAt,detail:[data.protocolCode,data.protocolName].filter(Boolean).join(' · ')},
    finish:data.finishedAt?{at:data.finishedAt,detail:data.result}:null,
  };
}

/** Carga el registro y lo mantiene al día mientras el caso está abierto; si una recarga falla, queda lo último que llegó. */
function usePatrolRecord(patrolExecutionId:string){
  const [record,setRecord]=useState<PatrolRecord|null>(null);
  const [failed,setFailed]=useState(false);
  useEffect(()=>{
    let active=true;
    setRecord(null);setFailed(false);
    const load=()=>void api.consignmentExecution(`patrol-execution-${patrolExecutionId}`)
      .then(item=>{if(active){setRecord(toPatrolRecord(item));setFailed(false)}})
      .catch(()=>{if(active)setFailed(true)});
    load();
    const timer=window.setInterval(()=>{if(document.visibilityState==='visible')load()},CONSOLE_SOURCE_REFRESH_MS);
    return()=>{active=false;window.clearInterval(timer)};
  },[patrolExecutionId]);
  return {record,failed};
}

const hasReview=(review:CheckpointReview,checkpoint:RoundCheckpoint)=>review.captures.some(capture=>capture.reviewId===checkpoint.reviewId);

/**
 * «Registro de ejecución» de una patrulla en la Consola, con la misma presentación de Consignas. Si el caso es una ronda que
 * VISINT rechazó, cada hito rechazado lleva además la decisión del monitorista («Cumple» / «No cumple», o todos de una vez).
 * `fallback`: lo que se muestra si el registro no se puede consultar, no tiene hitos o le falta alguno de los que hay que decidir.
 */
export function PatrolCaseLog({patrolExecutionId,round,editable=false,decisions={},onDecide,fallback}:{
  patrolExecutionId:string;round?:PatrolRound|null;editable?:boolean;decisions?:Record<string,CheckpointDecision>;
  onDecide?:(reviewIds:string[],decision:CheckpointDecision)=>void;fallback:ReactNode;
}){
  const {record,failed}=usePatrolRecord(patrolExecutionId);
  if(!record)return failed?<>{fallback}</>
    :<RecordCard icon={Layers} title="Registro de ejecución"><p role="status">Cargando el registro de la patrulla…</p></RecordCard>;
  const checkpoints=round?.checkpoints??[];
  if(!record.reviews.length||checkpoints.some(c=>!record.reviews.some(review=>hasReview(review,c))))return <>{fallback}</>;

  // En los hitos por decidir manda la decisión del caso, la misma que habilita los botones: el registro se recarga por su cuenta.
  const saved=new Map(checkpoints.map(c=>[c.reviewId,c.monitorDecision]));
  const reviews=record.reviews.map(review=>({...review,captures:review.captures.map(capture=>
    capture.reviewId&&saved.has(capture.reviewId)?{...capture,monitorDecision:saved.get(capture.reviewId)??null}:capture)}));
  const pending=checkpoints.filter(c=>!c.monitorDecision);
  const decisionOf=(c:RoundCheckpoint)=>c.monitorDecision??decisions[c.reviewId]??null;
  const missing=checkpoints.filter(c=>!decisionOf(c)).length;
  const failing=checkpoints.filter(c=>decisionOf(c)==='CONFIRMED').length;
  const choose=editable&&!!onDecide&&pending.length>0;
  const decideAll=(decision:CheckpointDecision)=>onDecide?.(pending.map(c=>c.reviewId),decision);

  return <PatrolExecutionLog reviews={reviews} eventId={patrolExecutionId} start={record.start} finish={record.finish}
    actions={choose&&pending.length>1&&<div className="vis-round__all">
      <button type="button" onClick={()=>decideAll('CONFIRMED')}><XCircle size={15} aria-hidden="true"/>No cumplen todos</button>
      <button type="button" onClick={()=>decideAll('DISMISSED')}><CheckCircle2 size={15} aria-hidden="true"/>Cumplen todos</button>
    </div>}
    renderDecision={(review,title)=>pending.filter(c=>hasReview(review,c)).map(c=>{
      if(!choose)return <span key={c.reviewId} className="cj-patrol-log__visint cj-patrol-log__visint--neutral"><CircleDashed size={14} aria-hidden="true"/>Comando: Pendiente</span>;
      const chosen=decisions[c.reviewId];
      return <div key={c.reviewId} className="vis-round__choice" role="group" aria-label={`Decisión del ${title}`}>
        <button type="button" aria-pressed={chosen==='DISMISSED'} className={chosen==='DISMISSED'?'is-ok':''} onClick={()=>onDecide?.([c.reviewId],'DISMISSED')}>Cumple</button>
        <button type="button" aria-pressed={chosen==='CONFIRMED'} className={chosen==='CONFIRMED'?'is-fail':''} onClick={()=>onDecide?.([c.reviewId],'CONFIRMED')}>No cumple</button>
      </div>;
    })}
    footer={choose&&<p className={`vis-round__result${missing?'':failing?' is-fail':' is-ok'}`} aria-live="polite">
      {missing?`Falta decidir ${missing} ${missing===1?'hito':'hitos'}.`
        :failing?`La ronda no cumple: se puede generar un incidente con ${failing} ${failing===1?'hito':'hitos'}.`
        :'La ronda cumple: la alerta se descarta.'}
    </p>}/>;
}
