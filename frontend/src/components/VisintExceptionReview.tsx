import {useEffect,useState,type ReactNode} from 'react';
import {AlertTriangle, CalendarDays, CheckCircle2, Clock3, Gauge, Gavel, Hash, ScanFace, Target, XCircle} from 'lucide-react';
import {Textarea} from '../ui/Field';
import PhraseSelect from './PhraseSelect';
import {api} from '../api';
import {errorMessage} from '../lib/errors';
import {QUICK_PHRASE_LABEL,QuickPhrases,type QuickPhraseKind} from './QuickPhrases';
import './VisintExceptionReview.css';
import PorteDetail from './PorteDetail';
import {visintReasonExplanation} from '../pages/visintReasonCodes';

import {dateFormatter} from '../lib/format';

/** Ejecución que VISINT evaluó como "no cumple" el umbral (GET /api/visint/exceptions). */
export type VisintException={
  reviewId:string;executionId:string;module:string;validationType:'SITE'|'FACE'|'CREDENTIAL'|'UNIFORM';groupName:string|null;taskName:string|null;
  employeeName:string|null;executedAt:string;reviewedAt:string;companyId:string;companyName:string|null;companyCode:string|null;
  clientName:string|null;city:string|null;pointName:string|null;postName:string|null;findings:string|null;reasonCode:string|null;
  matchScore:number|null;matchThreshold:number;simulated:boolean;status:string;
  monitorDecision:'CONFIRMED'|'DISMISSED'|null;monitorComment:string|null;monitorBy:string|null;monitorAt:string|null;monitorRole?:string|null;
  pointId:string;postId:string;employeeId:string;
  /** Bitácora: documentos rechazados del mismo registro del visitante (una sola excepción por ingreso). */
  documents?:string[];
  documentRefs?:{executionId:string;name:string}[];
  /** Patrulla: la ronda terminada y la última foto rechazada de cada hito, con su decisión. */
  patrol?:PatrolRound|null;
  /** Relevo: todas sus fotos observadas (puesto, rostro, porte). Un solo caso y una sola decisión. */
  relief?:ReliefObservation[]|null;
  /** Estado en el listado de la Consola: PENDING, APPROVED (aprobada), DISCARDED o CONFIRMED (ya tiene incidente). */
  consoleStatus?:'PENDING'|'APPROVED'|'DISCARDED'|'CONFIRMED';
  /** Observación que escribió el Agente en la app del Operador; se muestra en el detalle. */
  agentObservation?:string|null;observationReason?:string|null;management?:string|null;
  /** Estado de la sanción que salió del incidente emitido desde la excepción (sanction.status); null si no hay. */
  sanctionStatus?:string|null;
  /** Página de la Consola: incidente más reciente notificado desde la excepción (null si no tiene). */
  incident?:{id:string;code:string;status:string;sanction?:boolean|null}|null;
  /** El mismo relevo se registró tarde: un solo caso, con las fotos y la tardanza en una fila y una sola decisión. */
  late?:LateRelief|null;
};
/** Relevo registrado tarde. incident: el emitido (o en borrador) desde la tardanza; previous: faltas ya gestionadas de otros agentes del turno. */
export type LateRelief={caseId:string;code:string;expectedFrom:string;expectedTo:string|null;detail:string;
  previous?:{incidentId:string;code:string;employeeName:string}[]|null;incident?:{id:string;code:string;status:string;sanctionStatus?:string|null}|null};
export type ReliefObservation={reviewId:string;executionId:string;validationType:VisintException['validationType'];name:string;reasonCode:string|null;
  matchScore:number|null;matchThreshold:number;simulated:boolean;executedAt:string;reviewedAt:string;monitorDecision:'CONFIRMED'|'DISMISSED'|null};
export type RoundCheckpoint={reviewId:string;executionId:string;name:string;matchScore:number|null;matchThreshold:number|null;monitorDecision:'CONFIRMED'|'DISMISSED'|null};
export type PatrolRound={id:string;name:string;startedAt:string|null;finishedAt:string|null;checkpoints:RoundCheckpoint[];/** Hitos de la ronda marcados cumplidos. Sirve para distinguir Observada de Rechazada. */passedCheckpoints?:number};
export type CheckpointDecision='CONFIRMED'|'DISMISSED';

/** Título de la ronda en la bandeja: "Ronda X · 2 hitos no cumplen". */
export const roundTitle=(round:PatrolRound)=>{const n=round.checkpoints.length;return `${round.name} · ${n} ${n===1?'hito no cumple':'hitos no cumplen'}`};
/** Observaciones del relevo cuando hay más de una; con una sola, el caso se muestra como siempre. */
export const reliefGroup=(x:VisintException)=>(x.relief?.length??0)>1?x.relief!:null;
/** Fotos que se listan una por una: las del relevo con varias o, si además se registró tarde, también la única. */
export const reliefPhotos=(x:VisintException)=>reliefGroup(x)??(x.late&&x.relief?.length?x.relief:null);
/** Motivos del caso: cada foto observada y, si se registró tarde, la tardanza. */
export const reliefReasons=(x:VisintException)=>(x.relief?.length??0)+(x.late?1:0);
export const reliefGroupTitle=(items:ReliefObservation[])=>`Relevo con ${items.length} observaciones de VISINT`;
/** Resultado en una frase: motivo y, si se compara con una referencia, la coincidencia. */
export const observationText=(o:ReliefObservation)=>`${reasonLabel(o.reasonCode,o.validationType)}${o.validationType==='UNIFORM'?'':` · ${pct(o.matchScore)} de coincidencia (umbral ${pct(o.matchThreshold)})`}${o.simulated?' · VISINT simulado':''}`;
/** Hitos que el monitorista confirmó como "no cumple" (los que van al incidente). */
export const confirmedCheckpoints=(round:PatrolRound)=>round.checkpoints.filter(c=>c.monitorDecision==='CONFIRMED');

/** Incidente de Consola que se generó desde la excepción para aplicar la sanción (opción "¿Genera sanción?"). */
export type VisintSanctionIncident={id:string;code:string;status:string;sanction:boolean};

export const moduleLabel=(value:string)=>({PATRULLA:'Patrulla',CONSIGNA:'Consigna',BITACORA:'Bitácora',RELEVO:'Relevo'} as Record<string,string>)[value]??value;
const pct=(value:number|null)=>value==null?'Sin dato':`${Math.round(value*100)} %`;
const fmt=(value:string|null)=>value?dateFormatter('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value)):'—';
/** Motivo de VISINT en palabras; el código queda en el resumen operativo. */
/** Código sin el identificador de la foto de referencia (REFERENCE_NO_FACE:<id> → REFERENCE_NO_FACE). */
const reasonCode=(code:string)=>code.includes(':')?code.slice(0,code.indexOf(':')).trim().toUpperCase():code.trim().toUpperCase();
export const reasonLabel=(code:string|null,type?:VisintException['validationType'])=>code==null?'Sin dato':type==='UNIFORM'?(reasonCode(code)==='HUMAN_REVIEW_REQUIRED'?'Porte para revisar':reasonCode(code)==='UNIFORM_NON_COMPLIANT'?'No cumple el porte':visintReasonExplanation(code,type)):(type==='FACE'?{NO_REFERENCE_ABOVE_THRESHOLD:'El rostro no alcanza el umbral',FAIL_NO_MATCH:'El rostro no coincide con la foto del agente',NO_FACE:'No se detectó un rostro en la foto',MULTIPLE_FACES:'Hay más de un rostro en la foto',REFERENCE_NO_FACE:'La referencia no tiene rostro',REFERENCE_MULTIPLE_FACES:'La referencia tiene más de un rostro'} as Record<string,string>:type==='CREDENTIAL'?{NO_REFERENCE_ABOVE_THRESHOLD:'El documento no alcanza el umbral',FAIL_NO_MATCH:'No coincide con el modelo del documento'} as Record<string,string>:{} as Record<string,string>)[reasonCode(code)]??({
  NO_REFERENCE_ABOVE_THRESHOLD:'Ninguna foto estándar alcanza el umbral',FAIL_NO_MATCH:'No coincide con la foto estándar',
  BLURRY:'Foto borrosa',TOO_DARK:'Foto demasiado oscura',TOO_BRIGHT:'Foto demasiado clara',LOW_RESOLUTION:'Resolución insuficiente',
  IMAGE_UNREADABLE:'La foto no se puede abrir',REFERENCE_UNREADABLE:'La referencia no se puede abrir',
  IN_PROGRESS:'VISINT todavía está procesando',QUEUE_TIMEOUT:'VISINT no respondió a tiempo',INTERNAL_ERROR:'Falla interna de VISINT',
} as Record<string,string>)[reasonCode(code)]??'VISINT no informó un motivo reconocido';
export const validationLabel=(value:VisintException['validationType'])=>value==='UNIFORM'?'Uniforme y presentación':value==='FACE'?'Rostro del agente':value==='CREDENTIAL'?'Credencial':'Foto del lugar vs. foto estándar';

function Detail({icon,label,value}:{icon:ReactNode;label:string;value:string}){return <div><dt>{icon}{label}</dt><dd>{value}</dd></div>}

/** Resultado de VISINT con la misma lista de datos que el resto del detalle de Consola. */
export function VisintResult({item}:{item:VisintException}){
  return <section className="csl-view-note">
    <h4>Resultado de VISINT</h4>
    <dl className="csl-detail-list csl-view-details">
      <Detail icon={<ScanFace size={14}/>} label="Validación" value={validationLabel(item.validationType)}/>
      <Detail icon={<Hash size={14}/>} label="Motivo" value={`${reasonLabel(item.reasonCode,item.validationType)}${item.simulated?' (VISINT simulado)':''}`}/>
      {item.validationType!=='UNIFORM'&&<>
        <Detail icon={<Gauge size={14}/>} label="Coincidencia" value={pct(item.matchScore)}/>
        <Detail icon={<Target size={14}/>} label="Umbral exigido" value={pct(item.matchThreshold)}/>
      </>}
      <Detail icon={<Clock3 size={14}/>} label="Ejecutado" value={fmt(item.executedAt)}/>
      <Detail icon={<CalendarDays size={14}/>} label="Evaluado" value={fmt(item.reviewedAt)}/>
    </dl>
    {item.validationType==='UNIFORM'&&<PorteDetail executionId={item.executionId}/>}
  </section>;
}

/** Relevo con varias observaciones: cada una con su resultado y sus fotos. La decisión es una sola, abajo. */
export function ReliefObservations({items,late,renderEvidence}:{items:ReliefObservation[];late?:LateRelief|null;renderEvidence:(executionId:string)=>ReactNode}){
  return <section className="vis-round" aria-label={late?'Observaciones del relevo':'Observaciones de VISINT'}>
    <div className="vis-round__head"><div><h4>{late?'Observaciones del relevo':'Observaciones de VISINT'}</h4><p>Revise todas: la decisión es una sola para el relevo.</p></div></div>
    <ol className="vis-round__list">
      {late&&<li className="vis-round__item">
        <div className="vis-round__row"><div className="vis-round__name"><strong>Registrado tarde</strong><span>El turno empezaba {fmt(late.expectedFrom)}. {late.detail}</span></div>
          {late.incident&&late.incident.status!=='DRAFT'&&<span className="vis-round__badge is-fail">Incidente {late.incident.code}</span>}</div>
      </li>}
      {items.map(o=><li key={o.reviewId} className="vis-round__item">
        <div className="vis-round__row"><div className="vis-round__name"><strong>{o.name}</strong><span>{observationText(o)}</span></div>
          {o.monitorDecision&&<span className={`vis-round__badge ${o.monitorDecision==='CONFIRMED'?'is-fail':'is-ok'}`}>{o.monitorDecision==='CONFIRMED'?'No cumple':'Sí cumple'}</span>}</div>
        {o.validationType==='UNIFORM'&&<PorteDetail executionId={o.executionId}/>}
        {renderEvidence(o.executionId)}
      </li>)}
    </ol>
  </section>;
}

/**
 * Revisión del monitorista con el patrón de Novedades: comentario, aviso de estado y error.
 * Las acciones (Sí cumple, No cumple, Generar sanción) van en el pie del panel.
 */
/** Textos del caso que corresponde: no cumple, sí cumple, o ambos mientras la ronda no está decidida. */
function phraseKinds(round:PatrolRound|null|undefined,decisions?:Record<string,CheckpointDecision>):QuickPhraseKind[]{
  if(!round)return ['CONFIRM','DISMISS'];
  const marks=round.checkpoints.map(c=>c.monitorDecision??decisions?.[c.reviewId]??null);
  const fails=marks.some(d=>d==='CONFIRMED');
  const pending=marks.some(d=>!d);
  if(fails)return ['PATROL_CONFIRM'];
  if(!pending)return ['PATROL_DISMISS'];
  return ['PATROL_CONFIRM','PATROL_DISMISS'];
}
const CUSTOM_COMMENT='__custom';
/**
 * Selector de textos prearmados para la gestión del monitorista: la opción elegida llena el «Comentario de revisión»
 * (obligatorio), que después se puede editar; «Escribir un comentario personalizado» lo deja en blanco para redactarlo.
 */
export function ReviewPhraseSelect({kinds,comment,onCommentChange,field='Comentario de revisión'}:{
  kinds:QuickPhraseKind[];comment:string;onCommentChange:(value:string)=>void;
  /** Nombre del campo obligatorio que el texto elegido completa. */
  field?:string;
}){
  const [phrases,setPhrases]=useState<{id:string;kind:string;body:string}[]>([]);
  const [choice,setChoice]=useState('');
  const [error,setError]=useState('');
  const [managing,setManaging]=useState(false);
  const [catalogRevision,setCatalogRevision]=useState(0);
  const wanted=kinds.join(',');
  useEffect(()=>{
    let alive=true;setError('');
    api.quickPhrases().then(all=>{if(alive)setPhrases(wanted.split(',').flatMap(kind=>all?.[kind]??[]))})
      .catch(e=>{if(alive)setError(errorMessage(e,{fallback:'No se pudieron cargar los textos prearmados; escriba el comentario.'}))});
    return()=>{alive=false};
  },[wanted,catalogRevision]);
  // El comentario se editó a mano o se limpió: el selector deja de mostrar un texto que ya no es el del comentario.
  const selected=phrases.find(p=>p.id===choice);
  const value=selected?.body===comment||(choice===CUSTOM_COMMENT&&!comment.trim())?choice:comment.trim()?CUSTOM_COMMENT:'';
  return <div className="vis-review-phrases">
    <p style={{margin:'0 0 6px',fontSize:13,color:'var(--cj-text-secondary)'}}>Textos prearmados para la gestión del monitorista: elija uno para completar «{field}» (obligatorio) o escriba uno personalizado. Si ya escribió algo, el texto elegido se suma al final; después puede editarlo.</p>
    <PhraseSelect ariaLabel={`Texto prearmado para ${field}`} placeholder="Seleccione un texto prearmado" value={value}
      options={[...phrases.map(p=>({value:p.id,label:p.body,tag:kinds.length>1?QUICK_PHRASE_LABEL[p.kind as QuickPhraseKind]??p.kind:undefined})),{value:CUSTOM_COMMENT,label:'Escribir un comentario personalizado…',action:true}]}
      onChange={next=>{
        setChoice(next);
        // Nunca se pierde lo escrito a mano: un texto del catálogo se reemplaza; uno propio se conserva y el elegido se suma.
        const written=comment.trim();
        const fromCatalog=!written||phrases.some(p=>p.body.trim()===written);
        const body=phrases.find(p=>p.id===next)?.body??'';
        if(next===CUSTOM_COMMENT){if(fromCatalog)onCommentChange('')}
        else onCommentChange(fromCatalog?body:written.includes(body.trim())?comment:`${written} ${body}`);
      }}/>
    <button type="button" className="phrase-manage" aria-expanded={managing} onClick={()=>setManaging(current=>!current)}>{managing?'Cerrar administración de textos':'Administrar textos prearmados'}</button>
    {managing&&kinds.map(kind=><QuickPhrases key={kind} kind={kind} value="" onChange={()=>{}} manage onCatalogChange={()=>setCatalogRevision(x=>x+1)}/>)}
    {error&&<p role="alert" style={{margin:'6px 0 0',fontSize:13,color:'var(--cj-danger-text)'}}>{error}</p>}
  </div>;
}
export function VisintReview({item,editable,comment,onCommentChange,error,sanctionIncident,decisions}:{
  item:VisintException;editable:boolean;comment:string;onCommentChange:(value:string)=>void;error:string;
  sanctionIncident?:VisintSanctionIncident|null;decisions?:Record<string,CheckpointDecision>;
}){
  const pending=!item.monitorDecision;
  const round=item.patrol;
  // La tardanza del mismo relevo ya tiene su incidente: el caso se cierra con ese y no se genera otro.
  const late=item.late?.incident;
  const issuedLate=late&&late.status!=='DRAFT'&&(!sanctionIncident||sanctionIncident.status==='DRAFT')?late:null;
  const failing=round?confirmedCheckpoints(round).length:0;
  const kinds=phraseKinds(round,decisions);
  return <>
    {pending&&editable
      ?<div className="vis-review-comment">
        <h4 style={{margin:0,fontSize:15,fontWeight:700,color:'var(--cj-text)'}}>Gestión del monitorista</h4>
        <ReviewPhraseSelect kinds={kinds} comment={comment} onCommentChange={onCommentChange}/>
        <Textarea label="Comentario de revisión" required value={comment} maxLength={1000} onChange={event=>onCommentChange(event.target.value)} placeholder={round?'Obligatorio, uno para toda la ronda: la acción correctiva si algún hito no cumple, o el motivo si todos cumplen.':'Obligatorio: la acción correctiva si no cumple, o el motivo si la ejecución sí cumple.'}/>
      </div>
      :<label className="nov-modal-field"><h4 style={{margin:'0 0 8px',fontSize:15,fontWeight:700,color:'var(--cj-text)'}}>Gestión del monitorista</h4><span>Comentario de revisión</span>
        <div className={`nov-readonly-copy${item.monitorComment?'':' empty'}`}>{item.monitorComment||'Sin revisión registrada.'}</div></label>}
    {pending&&<div className="nov-publication confirmed"><ScanFace size={16}/><span>{round?'Pendiente: marque cada hito como «Cumple» o «No cumple», escriba el comentario y guarde la decisión de la ronda.':reliefReasons(item)>1?`Pendiente: una sola decisión para las ${reliefReasons(item)} observaciones del relevo. Marque «No cumple» (con la acción correctiva) o «Sí cumple» (con el motivo).`:'Pendiente: marque «No cumple» (con la acción correctiva) o «Sí cumple» (con el motivo).'}</span></div>}
    {item.monitorDecision==='CONFIRMED'&&<div className="nov-publication approved"><CheckCircle2 size={16}/><span>{round?`No cumple: la ronda tiene ${failing} ${failing===1?'hito que no cumple':'hitos que no cumplen'}`:'No cumple: acción correctiva registrada'} · {item.monitorBy} · {fmt(item.monitorAt)}</span></div>}
    {item.monitorDecision==='DISMISSED'&&<div className="nov-publication discarded"><XCircle size={16}/><span>{round?'Sí cumple: la ronda cumple, alerta cerrada':'Sí cumple: alerta cerrada'} · {item.monitorBy} · {fmt(item.monitorAt)}</span></div>}
    {item.monitorDecision==='CONFIRMED'&&(issuedLate
      ?<div className="nov-publication finalized"><Gavel size={16}/><span>Confirmada: incidente {issuedLate.code}, emitido por registrar el relevo tarde.</span></div>
      :sanctionIncident
      ?<div className="nov-publication finalized"><Gavel size={16}/><span>{item.consoleStatus==='CONFIRMED'?'Confirmada: ':'Falta notificar el incidente '}{item.consoleStatus==='CONFIRMED'?'incidente':`(${sanctionIncident.status==='DRAFT'?'borrador':sanctionIncident.status.toLowerCase()})`} {sanctionIncident.code}{sanctionIncident.status==='FINALIZED'?' (finalizado)':''}{sanctionIncident.sanction?' con sanción':' sin sanción'}.</span></div>
      :editable&&<div className="nov-publication discarded"><Gavel size={16}/><span>{late?.status==='DRAFT'?`Para confirmarla, continúe el incidente ${late.code}.`:'Para confirmarla, genere el incidente: pasa a Confirmada con o sin sanción («¿Genera sanción?»).'}</span></div>)}
    {error&&<div className="nov-modal-error"><AlertTriangle size={15}/>{error}</div>}
  </>;
}

/**
 * Ronda de patrulla: cada hito con su foto y su referencia, y la decisión del monitorista hito por hito
 * (o todos de una vez). La ronda no cumple si al menos un hito no cumple.
 */
export function PatrolRoundReview({round,editable,decisions,onDecide,renderEvidence}:{
  round:PatrolRound;editable:boolean;decisions:Record<string,CheckpointDecision>;
  onDecide:(reviewIds:string[],decision:CheckpointDecision)=>void;renderEvidence:(executionId:string)=>ReactNode;
}){
  const pending=round.checkpoints.filter(c=>!c.monitorDecision);
  const choose=pending.length>0&&editable;
  const decisionOf=(c:RoundCheckpoint)=>c.monitorDecision??decisions[c.reviewId]??null;
  const missing=round.checkpoints.filter(c=>!decisionOf(c)).length;
  const failing=round.checkpoints.filter(c=>decisionOf(c)==='CONFIRMED').length;
  return <div className="vis-round" role="group" aria-label="Hitos de la ronda">
    <div className="vis-round__head">
      <div><h4>Hitos de la ronda</h4><p>{round.name}{round.finishedAt?` · cerrada ${fmt(round.finishedAt)}`:''}</p></div>
      {choose&&<div className="vis-round__all">
        <button type="button" onClick={()=>onDecide(pending.map(c=>c.reviewId),'CONFIRMED')}><XCircle size={15} aria-hidden="true"/>No cumplen todos</button>
        <button type="button" onClick={()=>onDecide(pending.map(c=>c.reviewId),'DISMISSED')}><CheckCircle2 size={15} aria-hidden="true"/>Cumplen todos</button>
      </div>}
    </div>
    <ol className="vis-round__list">
      {round.checkpoints.map(c=>{const d=decisionOf(c);return <li key={c.reviewId} className={`vis-round__item${d==='CONFIRMED'?' is-fail':d==='DISMISSED'?' is-ok':''}`}>
        <div className="vis-round__row">
          <div className="vis-round__name"><strong>{c.name}</strong><span>{pct(c.matchScore)} de coincidencia · umbral {pct(c.matchThreshold)}</span></div>
          {!c.monitorDecision&&editable
            ?<div className="vis-round__choice" role="group" aria-label={`Decisión del hito ${c.name}`}>
              <button type="button" aria-pressed={d==='DISMISSED'} className={d==='DISMISSED'?'is-ok':''} onClick={()=>onDecide([c.reviewId],'DISMISSED')}>Cumple</button>
              <button type="button" aria-pressed={d==='CONFIRMED'} className={d==='CONFIRMED'?'is-fail':''} onClick={()=>onDecide([c.reviewId],'CONFIRMED')}>No cumple</button>
            </div>
            :<span className={`vis-round__badge${d==='CONFIRMED'?' is-fail':d==='DISMISSED'?' is-ok':''}`}>{d==='CONFIRMED'?'Aprobado':d==='DISMISSED'?'Descartado':'Pendiente'}</span>}
        </div>
        {renderEvidence(c.executionId)}
      </li>})}
    </ol>
    {choose&&<p className={`vis-round__result${missing?'':failing?' is-fail':' is-ok'}`} aria-live="polite">
      {missing?`Falta decidir ${missing} ${missing===1?'hito':'hitos'}.`
        :failing?`La ronda no cumple: se puede generar un incidente con ${failing} ${failing===1?'hito':'hitos'}.`
        :'La ronda cumple: la alerta se descarta.'}
    </p>}
  </div>;
}
