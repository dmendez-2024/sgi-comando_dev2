import {useEffect, useId, useState} from 'react';
import {Check, CheckCircle2, ChevronDown, CircleDashed, Expand, Image as ImageIcon, Layers, MessageSquareWarning, TriangleAlert, XCircle} from 'lucide-react';
import {api} from '../api';
import {ImageCarousel, type CarouselImage} from '../components/ImageCarousel';
import {formatGuayaquilDayMonthTime, formatPercent} from '../lib/format';
import type {Tone} from '../ui/statusCatalog';
import {visintReasonExplanation, type VisintValidation} from './visintReasonCodes';
import './PatrolVisintReview.css';

/** Una captura de un hito: la foto y la observación del Agente y su VISINT. */
export type CheckpointCapture={executedAt:string|null;observation:string|null;photoId?:string|null;visintStatus:string|null;matchScore:number|null;
  matchThreshold:number|null;reasonCode:string|null;validationType:VisintValidation|null;monitorDecision:'CONFIRMED'|'DISMISSED'|null};
/** Hito registrado de una patrulla con sus capturas en orden (solo llega en el detalle); la última es la que vale. */
export type CheckpointReview={name:string|null;referenceId?:string|null;captures:CheckpointCapture[]};

/** Fotos de las capturas y fotos estándar de los hitos que ya se muestran en esta sección (para no repetirlas en las galerías). */
export function checkpointPhotoIds(list:CheckpointReview[]):{evidence:string[];references:string[]}{
  return {evidence:list.flatMap(c=>c.captures.map(x=>x.photoId).filter((x):x is string=>!!x)),
    references:list.map(c=>c.referenceId).filter((x):x is string=>!!x)};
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
type LoadedPhoto={url:string|null;mime?:string;loading:boolean};
const photoKey=(kind:PhotoKind,id:string)=>`${kind}:${id}`;

/** Descarga cada foto por separado (la del Agente y la estándar): se pinta al llegar y una lenta no frena a las demás. */
function useCheckpointPhotos(eventId:string|undefined,reviews:CheckpointReview[]){
  const {evidence,references}=checkpointPhotoIds(reviews);
  const wanted=[...evidence.map(id=>({kind:'evidence' as const,id})),...references.map(id=>({kind:'reference' as const,id}))];
  const signature=`${eventId}|${wanted.map(w=>photoKey(w.kind,w.id)).join(',')}`;
  const [photos,setPhotos]=useState<Record<string,LoadedPhoto>>({});
  useEffect(()=>{
    let active=true;
    const urls:string[]=[];
    setPhotos(eventId?Object.fromEntries(wanted.map(w=>[photoKey(w.kind,w.id),{url:null,loading:true}])):{});
    if(eventId)wanted.forEach(w=>{
      const key=photoKey(w.kind,w.id);
      const settle=(url:string|null,mime?:string)=>{if(active)setPhotos(current=>({...current,[key]:{url,mime,loading:false}}))};
      void (w.kind==='evidence'?api.operationalEventEvidenceImage(eventId,w.id):api.operationalEventReferenceImage(eventId,w.id))
        .then(blob=>{const url=URL.createObjectURL(blob);if(active){urls.push(url);settle(url,blob.type)}else URL.revokeObjectURL(url)})
        .catch(()=>settle(null));
    });
    return()=>{active=false;urls.forEach(url=>URL.revokeObjectURL(url))};
  // wanted se recalcula en cada render; signature decide cuándo recargar.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  },[signature]);
  return photos;
}

/**
 * Casilla de foto del «Registro de ejecución»: la foto con el botón de expandir en la esquina (abre el visor) o, si no hay,
 * el recuadro punteado que lo dice («Sin evidencia», «Sin referencia», «No disponible»).
 */
function PhotoCell({photo,label,emptyText,onOpen}:{photo:LoadedPhoto|undefined;label:string;emptyText:string;onOpen:()=>void}){
  if(photo?.url)return <button type="button" className="cj-patrol-log__photo" aria-label={`Ampliar ${label.toLocaleLowerCase('es')}`} aria-haspopup="dialog" onClick={onOpen}>
    <img src={photo.url} alt={label}/><span className="cj-patrol-log__expand" aria-hidden="true"><Expand size={14}/></span></button>;
  if(photo?.loading)return <span className="cj-patrol-log__photo cj-patrol-log__photo--loading" role="img" aria-label={`Cargando ${label.toLocaleLowerCase('es')}`}/>;
  return <span className="cj-patrol-log__photo cj-patrol-log__photo--empty" role="img" aria-label={`${label}: ${emptyText}`}>
    <ImageIcon size={20} aria-hidden="true"/><small>{emptyText}</small></span>;
}

const VERDICT_ICON={PASS:CheckCircle2,FAIL:XCircle,NONE:CircleDashed};

/**
 * Iconos del hito con las palabras de la Consola: «VISINT: Aprobado · 62%» o «VISINT: Rechazado · 3% de 48%» y, si el monitorista
 * ya decidió, «Comando: Aprobado» o «Comando: Rechazado» al lado (en la Consola son dos columnas).
 */
function VisintChip({review}:{review:CheckpointReview}){
  const last=lastCapture(review),verdict=checkpointVerdict(review),Icon=VERDICT_ICON[verdict];
  const score=last?.matchScore!=null?formatPercent(points(last.matchScore)):'',minimum=last?.matchThreshold!=null?formatPercent(points(last.matchThreshold)):'';
  const text=verdict==='PASS'?`VISINT: Aprobado${score?` · ${score}`:''}`
    :verdict==='FAIL'?`VISINT: Rechazado${score?` · ${score}${minimum?` de ${minimum}`:''}`:''}`:'VISINT: Sin resultado';
  const decision=last?.monitorDecision;
  return <>
    <span className={`cj-patrol-log__visint cj-patrol-log__visint--${VERDICT_TONE[verdict]}`}><Icon size={14} aria-hidden="true"/>{text}</span>
    {decision&&<span className={`cj-patrol-log__visint cj-patrol-log__visint--${decision==='DISMISSED'?'success':'danger'}`}
      title={decision==='DISMISSED'?'El monitorista marcó «sí cumple».':'El monitorista marcó «no cumple».'}>
      {decision==='DISMISSED'?<CheckCircle2 size={14} aria-hidden="true"/>:<XCircle size={14} aria-hidden="true"/>}
      {decision==='DISMISSED'?'Comando: Aprobado':'Comando: Rechazado'}</span>}
  </>;
}

/** Inicio o fin de la patrulla en el registro: fecha y detalle (protocolo, resultado). */
export type PatrolLogEdge={at?:string|null;detail?:string};

type LogRow={key:string;at?:string|null;title:string;detail?:string;review?:CheckpointReview;index?:number};

/**
 * Registro de ejecución de la patrulla, como en la diapositiva: una fila por evento (inicio, cada hito, fin) con su foto
 * del Agente y la foto estándar lado a lado. En cada hito, el icono VISINT (pasó o no) y la observación del Agente en
 * amarillo; si repitió la foto, «N intentos» despliega cada intento con su foto.
 */
export function PatrolExecutionLog({reviews,eventId,start,finish}:{reviews:CheckpointReview[];eventId?:string;start?:PatrolLogEdge|null;finish?:PatrolLogEdge|null}){
  const photos=useCheckpointPhotos(eventId,reviews);
  const [viewing,setViewing]=useState<number|null>(null);
  // Los intentos de cada hito se despliegan por separado; varios pueden quedar abiertos a la vez.
  const [open,setOpen]=useState<ReadonlySet<number>>(()=>new Set());
  const toggle=(index:number)=>setOpen(current=>{const next=new Set(current);if(!next.delete(index))next.add(index);return next});
  const panelPrefix=useId();
  // El visor recorre, hito por hito, las fotos del Agente y la estándar que ya se descargaron.
  const gallery:(CarouselImage&{key:string})[]=reviews.flatMap((review,index)=>{
    const name=`Hito ${index+1} · ${displayName(review.name||`Hito ${index+1}`)}`,count=review.captures.length;
    const items=[...review.captures.map((capture,k)=>({key:capture.photoId?photoKey('evidence',capture.photoId):'',label:`${name} · evidencia${count>1?` (intento ${k+1})`:''}`})),
      {key:review.referenceId?photoKey('reference',review.referenceId):'',label:`${name} · referencia`}];
    return items.flatMap(item=>{const photo=item.key?photos[item.key]:undefined;
      return photo?.url?[{key:item.key,id:item.key,src:photo.url,mime:photo.mime,label:item.label,fit:'contain' as const}]:[]});
  });
  const openPhoto=(key:string)=>{const at=gallery.findIndex(image=>image.key===key);if(at>=0)setViewing(at)};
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
    <div className="cj-patrol-log__columns" aria-hidden="true"><span/><span>Evento</span><span>Evidencia</span><span>Referencia</span></div>
    <ol className="cj-patrol-log__list">
      {rows.map((row,position)=>{
        const review=row.review,index=row.index??0,last=review?lastCapture(review):undefined,attempts=review?.captures.length??0;
        const panelId=`${panelPrefix}-${index}`,reason=failureReason(last),observations=review?checkpointObservations(review):[];
        const edge=position===0?' cj-patrol-log__row--first':position===rows.length-1?' cj-patrol-log__row--last':'';
        return <li key={row.key} className={`cj-patrol-log__row${edge}`}>
          <span className="cj-patrol-log__rail" aria-hidden="true"/>
          <div className="cj-patrol-log__event">
            <span className="cj-patrol-log__time">{dateTime(row.at)}</span>
            <b className="cj-patrol-log__title">{row.title}</b>
            {row.detail&&<span className="cj-patrol-log__detail">{row.detail}</span>}
            {review&&<VisintChip review={review}/>}
            {observations.map(text=><p key={text} className="cj-patrol-log__observation">
              <MessageSquareWarning size={15} aria-hidden="true"/><span>“{text}”</span></p>)}
            {attempts>1&&<button type="button" className="cj-patrol-log__link" aria-expanded={open.has(index)} aria-controls={panelId}
              onClick={()=>toggle(index)}>{attempts} intentos<ChevronDown size={12} aria-hidden="true"/></button>}
            {review&&attempts>1&&open.has(index)&&<ul id={panelId} className="cj-patrol-log__attempts">
              {review.captures.map((capture,k)=>{const current=k===attempts-1,photo=capture.photoId?photos[photoKey('evidence',capture.photoId)]:undefined;
                return <li key={k} className={current?'cj-patrol-log__attempt--current':undefined}>
                  <span>Intento {k+1} · {dateTime(capture.executedAt)}{current?' · válido':''}</span>
                  <span>{capture.matchScore!=null?formatPercent(points(capture.matchScore)):'—'}</span>
                  {photo?.url&&<button type="button" className="cj-patrol-log__link" aria-haspopup="dialog" aria-label={`Ver foto del intento ${k+1}`}
                    onClick={()=>openPhoto(photoKey('evidence',capture.photoId!))}>Ver foto</button>}
                </li>})}
            </ul>}
            {reason&&reason!==commonReason&&<p className="cj-patrol-log__muted">{reason}</p>}
          </div>
          <PhotoCell label={review?`Evidencia del hito ${index+1}`:'Evidencia'} emptyText={review&&last?.photoId?'No disponible':'Sin evidencia'}
            photo={review&&last?.photoId?photos[photoKey('evidence',last.photoId)]:undefined}
            onOpen={()=>last?.photoId&&openPhoto(photoKey('evidence',last.photoId))}/>
          <PhotoCell label={review?`Referencia del hito ${index+1}`:'Referencia'} emptyText={review?.referenceId?'No disponible':'Sin referencia'}
            photo={review?.referenceId?photos[photoKey('reference',review.referenceId)]:undefined}
            onOpen={()=>review?.referenceId&&openPhoto(photoKey('reference',review.referenceId))}/>
        </li>;
      })}
    </ol>
    {commonReason&&<p className="cj-patrol-log__footnote">{commonReason}</p>}
    {viewing!==null&&gallery.length>0&&<ImageCarousel images={gallery} index={Math.min(viewing,gallery.length-1)} onIndexChange={setViewing}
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
