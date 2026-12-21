import {useId, useState} from 'react';
import {ChevronDown, MessageSquare, TriangleAlert} from 'lucide-react';
import {formatGuayaquilDayMonthTime, formatPercent} from '../lib/format';
import type {Tone} from '../ui/statusCatalog';
import {visintReasonExplanation, type VisintValidation} from './visintReasonCodes';
import './PatrolVisintReview.css';

/** Una captura de un hito: la observación del Agente y su VISINT. */
export type CheckpointCapture={executedAt:string|null;observation:string|null;visintStatus:string|null;matchScore:number|null;
  matchThreshold:number|null;reasonCode:string|null;validationType:VisintValidation|null;monitorDecision:'CONFIRMED'|'DISMISSED'|null};
/** Hito registrado de una patrulla con sus capturas en orden (solo llega en el detalle); la última es la que vale. */
export type CheckpointReview={name:string|null;captures:CheckpointCapture[]};

type Verdict='PASS'|'FAIL'|'NONE';
/** Resultado VISINT de una captura: la decisión del monitorista manda sobre el resultado automático. */
const captureVerdict=(c:CheckpointCapture):Verdict=>c.monitorDecision==='DISMISSED'?'PASS':c.monitorDecision==='CONFIRMED'?'FAIL'
  :c.visintStatus==='PASSED'?'PASS':c.visintStatus==='FAILED'?'FAIL':'NONE';
const lastCapture=(c:CheckpointReview):CheckpointCapture|undefined=>c.captures[c.captures.length-1];
/** El hito vale lo que su última captura (el Agente solo repite la foto si la anterior no cumplió). */
const checkpointVerdict=(c:CheckpointReview):Verdict=>{const last=lastCapture(c);return last?captureVerdict(last):'NONE'};
const VERDICT_TONE:Record<Verdict,Tone>={PASS:'success',FAIL:'danger',NONE:'neutral'};
/** VISINT compara por similitud: puede dar menos de 0, que para el monitorista es «nada parecido». Puntos de 0 a 100. */
const points=(value:number)=>Math.max(0,Math.min(100,Math.round(value*100)));
/** Observaciones distintas que el Agente dejó en las capturas de un hito. */
const checkpointObservations=(c:CheckpointReview)=>[...new Set(c.captures.map(x=>x.observation).filter((x):x is string=>!!x))];
const failureReason=(c:CheckpointCapture|undefined)=>c&&captureVerdict(c)==='FAIL'&&c.reasonCode&&c.reasonCode!=='OK'
  ?visintReasonExplanation(c.reasonCode,c.validationType??undefined):'';

const toDate=(value?:string|null)=>{if(!value)return null;const d=new Date(value);return Number.isNaN(d.getTime())?null:d};
/** Los hitos llegan en mayúsculas desde la configuración; se leen mejor en tipo oración. */
const displayName=(name:string)=>name===name.toLocaleUpperCase('es')&&/\p{Lu}{2}/u.test(name)?name.charAt(0)+name.slice(1).toLocaleLowerCase('es'):name;

/** Si la patrulla pasó VISINT: no pasa si algún hito no cumple. Para el campo «VISINT» de los datos de la ejecución. */
export function patrolVisint(list:CheckpointReview[]):{label:string;tone:Tone}{
  const total=list.length,failed=list.filter(c=>checkpointVerdict(c)==='FAIL').length,passed=list.filter(c=>checkpointVerdict(c)==='PASS').length;
  if(!total)return {label:'Sin hitos registrados',tone:'neutral'};
  if(failed)return {label:`No pasó · ${failed} de ${total} ${total===1?'hito':'hitos'} ${failed===1?'no cumple':'no cumplen'}`,tone:'danger'};
  if(!passed)return {label:'Sin resultado',tone:'neutral'};
  if(passed<total)return {label:`Pasó ${passed} de ${total} hitos · ${total-passed} sin resultado`,tone:'warning'};
  return {label:total===1?'Pasó · el hito cumple':`Pasó · los ${total} hitos cumplen`,tone:'success'};
}

/** Observación del Agente en una línea, para el campo de los datos de la ejecución. */
export function observationSummary(list:CheckpointReview[]):string{
  const observed=list.filter(c=>checkpointObservations(c).length);
  if(!observed.length)return 'Sin observación';
  const only=checkpointObservations(observed[0]);
  return observed.length===1&&only.length===1?only[0]:`En ${observed.length} de ${list.length} ${list.length===1?'hito':'hitos'} (detalle por hito)`;
}

/**
 * Aviso cuando hay hitos que no cumplen. Si el Agente dejó una misma observación, la contrasta con VISINT:
 * «El agente dijo “Todo en completo orden” en los 4 hitos, pero VISINT no validó ninguno.»
 */
function discrepancy(list:CheckpointReview[]):string{
  const total=list.length,failed=list.filter(c=>checkpointVerdict(c)==='FAIL').length;
  if(!failed)return '';
  const notValidated=failed===total?(total===1?'VISINT no lo validó':'VISINT no validó ninguno'):`VISINT no validó ${failed} de ${total}`;
  const observations=[...new Set(list.flatMap(checkpointObservations))];
  if(observations.length!==1)return failed===total
    ?(total===1?'VISINT no validó el hito.':`VISINT no validó ninguno de los ${total} hitos.`)
    :`VISINT no validó ${failed} de ${total} hitos.`;
  const said=list.filter(c=>checkpointObservations(c).length).length;
  const where=said===total?(total===1?'en el hito':`en los ${total} hitos`):`en ${said} de ${total} hitos`;
  return `El agente dijo “${observations[0]}” ${where}, pero ${notValidated}.`;
}

const percent=(value:number|null)=>value==null?'—':formatPercent(value);
const dateTime=(value?:string|null)=>{const d=toDate(value);return d?formatGuayaquilDayMonthTime(d):'—'};

/**
 * Fila de un hito con las columnas Hito · Coincide · Mínimo. Debajo del nombre va la hora de la foto que vale y, si el Agente
 * repitió la foto, el enlace «N intentos» que despliega cada intento. La observación del Agente siempre se ve.
 */
function CheckpointRow({review,index,open,onToggle,commonReason}:{review:CheckpointReview;index:number;open:boolean;onToggle:()=>void;commonReason:string}){
  const panelId=useId();
  const last=lastCapture(review),verdict=checkpointVerdict(review),tone=VERDICT_TONE[verdict];
  const score=last?.matchScore!=null?points(last.matchScore):null,threshold=last?.matchThreshold!=null?points(last.matchThreshold):null;
  const reason=failureReason(last),observations=checkpointObservations(review),attempts=review.captures.length;
  const name=displayName(review.name||`Hito ${index+1}`);
  return <div className="cj-visint-review__item">
    <div className="cj-visint-review__row">
      <span className="cj-visint-review__number" aria-hidden="true">{index+1}</span>
      <span className="cj-visint-review__name">
        <b>{name}</b>
        <small>{dateTime(last?.executedAt)}{attempts>1&&<> · <button type="button" className="cj-visint-review__attempts-toggle"
          aria-expanded={open} aria-controls={panelId} onClick={onToggle}>{attempts} intentos<ChevronDown size={12} aria-hidden="true"/></button></>}</small>
      </span>
      <b className={`cj-visint-review__score cj-visint-review__score--${tone}`} aria-label={`Coincide ${percent(score)}`}>{percent(score)}</b>
      <span className="cj-visint-review__minimum" aria-label={`Mínimo ${percent(threshold)}`}>{percent(threshold)}</span>
    </div>
    {attempts>1&&open&&<div id={panelId} className="cj-visint-review__attempts">
      {review.captures.map((capture,k)=>{const current=k===attempts-1;return <p key={k} className={`cj-visint-review__attempt${current?' cj-visint-review__attempt--current':''}`}>
        <span/>
        <span>Intento {k+1} · {dateTime(capture.executedAt)}{current?' · válido':''}</span>
        <span className="cj-visint-review__attempt-score">{capture.matchScore!=null?formatPercent(points(capture.matchScore)):'—'}</span>
        <span/>
      </p>})}
    </div>}
    {observations.map(text=><p key={text} className="cj-visint-review__observation">
      <MessageSquare size={16} aria-hidden="true"/><span><b>Agente:</b> “{text}”</span>
    </p>)}
    {reason&&reason!==commonReason&&<p className="cj-visint-review__muted">{reason}</p>}
    {last?.monitorDecision&&<p className="cj-visint-review__muted">{last.monitorDecision==='DISMISSED'?'Comando revisó y marcó «sí cumple».':'Comando revisó y confirmó «no cumple».'}</p>}
  </div>;
}

/** VISINT y observaciones por hito para el panel lateral: un aviso si no cumplen y una fila por hito con lo que coincide frente al mínimo. */
export function PatrolVisintReview({reviews}:{reviews:CheckpointReview[]}){
  const total=reviews.length,passed=reviews.filter(c=>checkpointVerdict(c)==='PASS').length,failed=reviews.filter(c=>checkpointVerdict(c)==='FAIL').length;
  // Los intentos de cada hito se despliegan por separado; varios pueden quedar abiertos a la vez.
  const [open,setOpen]=useState<ReadonlySet<number>>(()=>new Set());
  const toggle=(index:number)=>setOpen(current=>{const next=new Set(current);if(!next.delete(index))next.add(index);return next});
  const tone:Tone=passed===total?'success':failed?'danger':'warning';
  const failedReasons=[...new Set(reviews.filter(c=>checkpointVerdict(c)==='FAIL').map(c=>failureReason(lastCapture(c))))];
  const commonReason=failedReasons.length===1?failedReasons[0]:'';
  const alert=discrepancy(reviews);
  return <section className="cj-visint-review" aria-label="VISINT y observaciones por hito">
    <div className="cj-visint-review__header">
      <h4>VISINT y observaciones por hito</h4>
      <span className={`cj-visint-review__pill cj-visint-review__pill--${tone}`}>{passed} de {total} cumplen</span>
    </div>
    {alert&&<p className="cj-visint-review__alert" role="note"><TriangleAlert size={16} aria-hidden="true"/><span>{alert}</span></p>}
    <div className="cj-visint-review__list">
      <div className="cj-visint-review__columns" aria-hidden="true">
        <span/><span>Hito</span><span>Coincide</span><span>Mínimo</span>
      </div>
      {reviews.map((review,index)=><CheckpointRow key={index} review={review} index={index} open={open.has(index)} commonReason={commonReason}
        onToggle={()=>toggle(index)}/>)}
    </div>
    {commonReason&&<p className="cj-visint-review__footnote">{commonReason}</p>}
  </section>;
}
