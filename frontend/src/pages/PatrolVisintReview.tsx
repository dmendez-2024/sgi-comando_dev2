import {useId, useState, type ReactNode} from 'react';
import {Check, ChevronDown, Layers, MessageSquareWarning, TriangleAlert} from 'lucide-react';
import {api} from '../api';
import {PhotoCell, usePhotos, visintPoints, VisintChips} from '../components/EvidencePhotos';
import {ImageCarousel, type CarouselImage} from '../components/ImageCarousel';
import {formatGuayaquilDayMonthTime, formatPercent} from '../lib/format';
import type {Tone} from '../ui/statusCatalog';
import {visintReasonExplanation, type VisintValidation} from './visintReasonCodes';
import './PatrolVisintReview.css';

/** Una captura de un hito: la foto y la observación del Agente y su VISINT. */
export type CheckpointCapture={executedAt:string|null;observation:string|null;photoId?:string|null;visintStatus:string|null;matchScore:number|null;
  matchThreshold:number|null;reasonCode:string|null;validationType:VisintValidation|null;monitorDecision:'CONFIRMED'|'DISMISSED'|null;
  /** Para la Consola: la ejecución, su revisión y las fotos estándar que se enviaron a VISINT. */
  executionId?:string|null;reviewId?:string|null;referenceIds?:string[]|null};
/**
 * Hito registrado de una patrulla con sus capturas en orden (solo llega en el detalle); la última es la que vale.
 * `references`: las fotos estándar por mostrar y el registro que las sirve, en lugar de la vigente (`referenceId`).
 */
export type CheckpointReview={name:string|null;referenceId?:string|null;captures:CheckpointCapture[];references?:{eventId:string;ids:string[]}};
const referenceIds=(c:CheckpointReview):string[]=>c.references?c.references.ids:c.referenceId?[c.referenceId]:[];
/** La evidencia se compara contra las fotos estándar que se enviaron a VISINT, aunque después se cambien las del hito. */
export function withSentReferences(review:CheckpointReview):CheckpointReview{
  const last=review.captures[review.captures.length-1];
  if(!last?.executionId)return review;
  const ids=last.referenceIds?.length?last.referenceIds:review.referenceId?[review.referenceId]:[];
  return {...review,references:{eventId:last.executionId,ids}};
}

/** Fotos de las capturas y fotos estándar de los hitos que ya se muestran en esta sección (para no repetirlas en las galerías). */
export function checkpointPhotoIds(list:CheckpointReview[]):{evidence:string[];references:string[]}{
  return {evidence:list.flatMap(c=>c.captures.map(x=>x.photoId).filter((x):x is string=>!!x)),
    references:list.flatMap(referenceIds)};
}

type Verdict='PASS'|'FAIL'|'NONE';
/**
 * Resultado de VISINT en una captura, como la columna «Cumplimiento VISINT» de la Consola: solo lo que dijo VISINT. La decisión
 * del monitorista va aparte («Comando: Aprobado / Rechazado»), igual que la columna de resolución de la Consola.
 */
const captureVerdict=(c:CheckpointCapture):Verdict=>c.visintStatus==='PASSED'?'PASS':c.visintStatus==='FAILED'?'FAIL':'NONE';
const lastCapture=(c:CheckpointReview):CheckpointCapture|undefined=>c.captures[c.captures.length-1];
/** El hito vale lo que su última captura (el Agente solo repite la foto si la anterior no cumplió). */
const checkpointVerdict=(c:CheckpointReview):Verdict=>{const last=lastCapture(c);return last?captureVerdict(last):'NONE'};
/** Observaciones distintas que el Agente dejó en las capturas de un hito. */
const checkpointObservations=(c:CheckpointReview)=>[...new Set(c.captures.map(x=>x.observation).filter((x):x is string=>!!x))];
const failureReason=(c:CheckpointCapture|undefined)=>c&&captureVerdict(c)==='FAIL'&&c.reasonCode&&c.reasonCode!=='OK'
  ?visintReasonExplanation(c.reasonCode,c.validationType??undefined):'';

const toDate=(value?:string|null)=>{if(!value)return null;const d=new Date(value);return Number.isNaN(d.getTime())?null:d};
/** Los hitos llegan en mayúsculas desde la configuración; se leen mejor en tipo oración. */
const displayName=(name:string)=>name===name.toLocaleUpperCase('es')&&/\p{Lu}{2}/u.test(name)?name.charAt(0)+name.slice(1).toLocaleLowerCase('es'):name;

/** Cumplimiento VISINT de la patrulla con las palabras de la Consola: Rechazado si rechazó algún hito. Para el campo «VISINT». */
export function patrolVisint(list:CheckpointReview[]):{label:string;tone:Tone}{
  const total=list.length,failed=list.filter(c=>checkpointVerdict(c)==='FAIL').length,passed=list.filter(c=>checkpointVerdict(c)==='PASS').length;
  if(!total)return {label:'Sin hitos registrados',tone:'neutral'};
  if(failed)return {label:`Rechazado · ${failed} de ${total} ${total===1?'hito rechazado':'hitos rechazados'}`,tone:'danger'};
  if(!passed)return {label:'Sin resultado',tone:'neutral'};
  if(passed<total)return {label:`Pendiente · ${passed} de ${total} hitos aprobados, ${total-passed} sin resultado`,tone:'warning'};
  return {label:total===1?'Aprobado · el hito aprobado':`Aprobado · los ${total} hitos aprobados`,tone:'success'};
}

/** Observación del Agente en una línea, para el campo de los datos de la ejecución. */
export function observationSummary(list:CheckpointReview[]):string{
  const observed=list.filter(c=>checkpointObservations(c).length);
  if(!observed.length)return 'Sin observación';
  const only=checkpointObservations(observed[0]);
  return observed.length===1&&only.length===1?only[0]:`En ${observed.length} de ${list.length} ${list.length===1?'hito':'hitos'} (detalle por hito)`;
}

/**
 * Aviso cuando VISINT rechazó hitos. Si el Agente dejó una misma observación, la contrasta con VISINT:
 * «El agente dijo “Todo en completo orden” en los 4 hitos, pero VISINT rechazó los 4.»
 */
function discrepancy(list:CheckpointReview[]):string{
  const total=list.length,failed=list.filter(c=>checkpointVerdict(c)==='FAIL').length;
  if(!failed)return '';
  const rejected=failed===total?(total===1?'VISINT lo rechazó':`VISINT rechazó los ${total}`):`VISINT rechazó ${failed} de ${total}`;
  const observations=[...new Set(list.flatMap(checkpointObservations))];
  if(observations.length!==1)return failed===total
    ?(total===1?'VISINT rechazó el hito.':`VISINT rechazó los ${total} hitos.`)
    :`VISINT rechazó ${failed} de ${total} hitos.`;
  const said=list.filter(c=>checkpointObservations(c).length).length;
  const where=said===total?(total===1?'en el hito':`en los ${total} hitos`):`en ${said} de ${total} hitos`;
  return `El agente dijo “${observations[0]}” ${where}, pero ${rejected}.`;
}

const dateTime=(value?:string|null)=>{const d=toDate(value);return d?formatGuayaquilDayMonthTime(d):'—'};

type PhotoKind='evidence'|'reference';
const photoKey=(kind:PhotoKind,id:string)=>`${kind}:${id}`;

/** Las fotos de las capturas y las estándar de los hitos. */
function useCheckpointPhotos(eventId:string|undefined,reviews:CheckpointReview[]){
  return usePhotos(!eventId?[]:[
    ...checkpointPhotoIds(reviews).evidence.map(id=>({key:photoKey('evidence',id),source:eventId,load:()=>api.operationalEventEvidenceImage(eventId,id)})),
    ...reviews.flatMap(review=>referenceIds(review).map(id=>{const source=review.references?.eventId??eventId;
      return {key:photoKey('reference',id),source,load:()=>api.operationalEventReferenceImage(source,id)}})),
  ]);
}

/** Inicio o fin de la patrulla en el registro: fecha y detalle (protocolo, resultado). */
export type PatrolLogEdge={at?:string|null;detail?:string};

type LogRow={key:string;at?:string|null;title:string;detail?:string;review?:CheckpointReview;index?:number};

/**
 * Registro de ejecución de la patrulla, como en la diapositiva: una fila por evento (inicio, cada hito, fin) con su foto
 * del Agente y la foto estándar lado a lado. En cada hito, el icono VISINT (pasó o no) y la observación del Agente en
 * amarillo; si repitió la foto, «N intentos» despliega cada intento con su foto.
 * La Consola le agrega la decisión del monitorista (PatrolCaseLog): `actions` arriba, `renderDecision` en cada hito y `footer` al pie.
 */
export function PatrolExecutionLog({reviews,eventId,start,finish,actions,renderDecision,footer}:{reviews:CheckpointReview[];eventId?:string;start?:PatrolLogEdge|null;finish?:PatrolLogEdge|null;
  actions?:ReactNode;renderDecision?:(review:CheckpointReview,title:string)=>ReactNode;footer?:ReactNode}){
  const photos=useCheckpointPhotos(eventId,reviews);
  // Se guarda la foto y no su posición: mientras llegan las demás, la posición cambia y se vería la de otro hito.
  const [viewing,setViewing]=useState<string|null>(null);
  // Los intentos de cada hito se despliegan por separado; varios pueden quedar abiertos a la vez.
  const [open,setOpen]=useState<ReadonlySet<number>>(()=>new Set());
  const toggle=(index:number)=>setOpen(current=>{const next=new Set(current);if(!next.delete(index))next.add(index);return next});
  const panelPrefix=useId();
  // El visor recorre, hito por hito, las fotos del Agente y la estándar que ya se descargaron.
  const gallery:(CarouselImage&{key:string})[]=reviews.flatMap((review,index)=>{
    const name=`Hito ${index+1} · ${displayName(review.name||`Hito ${index+1}`)}`,count=review.captures.length;
    const items=[...review.captures.map((capture,k)=>({key:capture.photoId?photoKey('evidence',capture.photoId):'',label:`${name} · evidencia${count>1?` (intento ${k+1})`:''}`})),
      ...referenceIds(review).map((id,k,all)=>({key:photoKey('reference',id),label:`${name} · referencia${all.length>1?` ${k+1} de ${all.length}`:''}`}))];
    return items.flatMap(item=>{const photo=item.key?photos[item.key]:undefined;
      return photo?.url?[{key:item.key,id:item.key,src:photo.url,mime:photo.mime,label:item.label,fit:'contain' as const}]:[]});
  });
  const viewingAt=viewing===null?-1:gallery.findIndex(image=>image.key===viewing);
  const failedReasons=[...new Set(reviews.filter(c=>checkpointVerdict(c)==='FAIL').map(c=>failureReason(lastCapture(c))))];
  const commonReason=failedReasons.length===1?failedReasons[0]:'';
  const alert=discrepancy(reviews);
  const rows:LogRow[]=[
    ...(start?[{key:'start',at:start.at,title:'Inicio de patrulla',detail:start.detail}]:[]),
    ...reviews.map((review,index)=>({key:`hito-${index}`,at:lastCapture(review)?.executedAt,title:`Hito ${index+1} registrado`,
      detail:displayName(review.name||`Hito ${index+1}`),review,index})),
    ...(finish?[{key:'finish',at:finish.at,title:'Patrulla finalizada',detail:finish.detail}]:[]),
  ];
  return <section className="cj-patrol-log" aria-label="Registro de ejecución">
    <div className="cj-patrol-log__header">
      <span className="cj-patrol-log__header-icon" aria-hidden="true"><Layers size={18}/></span>
      <h4>Registro de ejecución</h4>
      <span className="cj-patrol-log__count">{rows.length} {rows.length===1?'evento':'eventos'}</span>
    </div>
    {alert&&<p className="cj-patrol-log__alert" role="note"><TriangleAlert size={16} aria-hidden="true"/><span>{alert}</span></p>}
    {actions}
    <div className="cj-patrol-log__columns" aria-hidden="true"><span/><span>Evento</span><span>Evidencia</span><span>Referencia</span></div>
    <ol className="cj-patrol-log__list">
      {rows.map((row,position)=>{
        const review=row.review,index=row.index??0,last=review?lastCapture(review):undefined,attempts=review?.captures.length??0;
        const panelId=`${panelPrefix}-${index}`,reason=failureReason(last),observations=review?checkpointObservations(review):[];
        // La casilla muestra la primera referencia que se pudo descargar; las demás van al visor («+N»).
        const references=review?referenceIds(review).map(id=>photoKey('reference',id)):[];
        const reference=references.find(key=>photos[key]?.url||photos[key]?.loading),moreReferences=references.filter(key=>key!==reference&&photos[key]?.url).length;
        const edge=position===0?' cj-patrol-log__row--first':position===rows.length-1?' cj-patrol-log__row--last':'';
        return <li key={row.key} className={`cj-patrol-log__row${edge}`}>
          <span className="cj-patrol-log__rail" aria-hidden="true"/>
          <div className="cj-patrol-log__event">
            <span className="cj-patrol-log__time">{dateTime(row.at)}</span>
            <b className="cj-patrol-log__title">{row.title}</b>
            {row.detail&&<span className="cj-patrol-log__detail">{row.detail}</span>}
            {review&&<VisintChips status={last?.visintStatus} score={last?.matchScore} threshold={last?.matchThreshold} decision={last?.monitorDecision}/>}
            {observations.map(text=><p key={text} className="cj-patrol-log__observation">
              <MessageSquareWarning size={15} aria-hidden="true"/><span>“{text}”</span></p>)}
            {attempts>1&&<button type="button" className="cj-patrol-log__link" aria-expanded={open.has(index)} aria-controls={panelId}
              onClick={()=>toggle(index)}>{attempts} intentos<ChevronDown size={12} aria-hidden="true"/></button>}
            {review&&attempts>1&&open.has(index)&&<ul id={panelId} className="cj-patrol-log__attempts">
              {review.captures.map((capture,k)=>{const current=k===attempts-1,photo=capture.photoId?photos[photoKey('evidence',capture.photoId)]:undefined;
                return <li key={k} className={current?'cj-patrol-log__attempt--current':undefined}>
                  <span>Intento {k+1} · {dateTime(capture.executedAt)}{current?' · válido':''}</span>
                  <span>{capture.matchScore!=null?formatPercent(visintPoints(capture.matchScore)):'—'}</span>
                  {photo?.url&&<button type="button" className="cj-patrol-log__link" aria-haspopup="dialog" aria-label={`Ver foto del intento ${k+1}`}
                    onClick={()=>setViewing(photoKey('evidence',capture.photoId!))}>Ver foto</button>}
                </li>})}
            </ul>}
            {reason&&reason!==commonReason&&<p className="cj-patrol-log__muted">{reason}</p>}
            {review&&renderDecision?.(review,`hito ${index+1}`)}
          </div>
          <PhotoCell label={review?`Evidencia del hito ${index+1}`:'Evidencia'} emptyText={review&&last?.photoId?'No disponible':'Sin evidencia'}
            photo={review&&last?.photoId?photos[photoKey('evidence',last.photoId)]:undefined}
            onOpen={()=>last?.photoId&&setViewing(photoKey('evidence',last.photoId))}/>
          <PhotoCell label={review?`Referencia del hito ${index+1}`:'Referencia'} emptyText={references.length?'No disponible':'Referencia no disponible'}
            photo={reference?photos[reference]:undefined} more={moreReferences} onOpen={()=>reference&&setViewing(reference)}/>
        </li>;
      })}
    </ol>
    {commonReason&&<p className="cj-patrol-log__footnote">{commonReason}</p>}
    {footer}
    {viewingAt>=0&&<ImageCarousel images={gallery} index={viewingAt} onIndexChange={index=>setViewing(gallery[index]?.key??null)}
      onClose={()=>setViewing(null)} title="Fotos de los hitos"/>}
  </section>;
}

/** Progreso de hitos como en la diapositiva: un paso por hito, con check verde si se registró, unidos por una línea. */
export function PatrolProgress({reviews,total}:{reviews:CheckpointReview[];total:number}){
  const count=Math.max(total,reviews.length),done=reviews.length;
  return <section className="cj-patrol-progress" aria-label="Progreso de hitos">
    <div className="cj-patrol-progress__header">
      <h4>Progreso de hitos</h4>
      <span className={`cj-patrol-progress__count${done>=count&&count>0?' cj-patrol-progress__count--done':''}`}>{done}/{count} completados</span>
    </div>
    <ol className="cj-patrol-progress__steps">
      {Array.from({length:count},(_,index)=>{const review=reviews[index],registered=index<done;
        return <li key={index} className={`cj-patrol-progress__step${registered?' cj-patrol-progress__step--done':''}`}>
          <span className="cj-patrol-progress__dot" aria-hidden="true">{registered?<Check size={14} strokeWidth={3}/>:index+1}</span>
          <b>Hito {index+1}</b>
          {review?.name&&<small title={displayName(review.name)}>{displayName(review.name)}</small>}
          <span className="sr-only">{registered?'registrado':'pendiente'}</span>
        </li>})}
    </ol>
  </section>;
}
