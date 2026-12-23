import {OPERATION_PAGE_POLL_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/RemainingPages.css';
import {useCallback,useEffect,useRef,useState} from 'react';
import {AlertTriangle,Ban,CalendarClock,Camera,CheckCircle2,Clock3,Images,Layers,MapPin,RefreshCw,ScanSearch,Send,ShieldCheck,User,X,XCircle} from 'lucide-react';
import {formatDateTime, formatShortDate, formatTime} from '../lib/format';
import {api,ApiError} from '../api';
import {formatNumber, formatOneDecimal, formatPercent} from '../lib/format';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import {errorMessage as describeError,serverMessage} from '../lib/errors';
import {visintReasonExplanation} from './visintReasonCodes';
import PorteDetail from '../components/PorteDetail';


type Review={id:string;status:string;reasonCode?:string|null;result:string|null;simulated:boolean;validationType?:'SITE'|'FACE'|'CREDENTIAL'|'UNIFORM';referenceSha256?:string|null};
type Row={id:string;executedAt:string;postCode:string;postName:string;protocolCode:string;protocolVersion:number;module:string;groupCode:string|null;groupName:string|null;taskCode:string|null;taskName:string|null;employeeName:string;captureNo:number;evidenceIds:string[];flags:string[];review:Review|null};
type ExecutionCounts={total:number;passed:number;failed:number;pending:number;errorFinal:number;withoutReview:number};
const EMPTY_COUNTS:ExecutionCounts={total:0,passed:0,failed:0,pending:0,errorFinal:0,withoutReview:0};
type Evidence={id:string;capturedAt:string;latitude:number|null;longitude:number|null;source:string;flags:string[];distanceM:number|null;radiusM:number|null};
type ReviewDetail=Review&{matchThreshold:number|null;matchScore:number|null;findings:string|null;matchedStandardImageId:string|null;reasonCode:string|null;modelVersion:string|null;standardImageVersion:number;attempts:number;lastError:string|null;createdAt:string;requestedAt:string|null;reviewedAt:string|null};
type Standard={id:string;position:number};
type Detail={row:Row;observation:string|null;standardNotes:string|null;evidences:Evidence[];standards:Standard[];review:ReviewDetail|null};
type Point={pointId:string;pointName:string;clientId:string;clientName:string;companyName:string};

/** Módulo de la tarea con foto. */
const MODULES:Record<string,string>={PATRULLA:'Patrulla',CONSIGNA:'Consigna',BITACORA:'Bitácora',RELEVO:'Relevo'};
const taskLabel=(r:Row)=>[r.taskCode,r.taskName].filter(Boolean).join(' · ');
const FLAGS:Record<string,string>={OUT_OF_RANGE:'Fuera del radio GPS'};
/** Motivos de VISINT en palabras para el usuario (ver visintReasonCodes). */
const REASONS:Record<string,string>={LOW_RESOLUTION:'resolución baja',FAIL_QUALITY:'calidad insuficiente'};
/** Distancia de la foto al punto configurado (solo aviso: nunca bloquea). */
const distance=(e?:Evidence)=>e?.distanceM==null?null:{out:e.radiusM!=null&&e.distanceM>e.radiusM,text:`A ${e.distanceM>=1000?`${formatOneDecimal(e.distanceM/1000)} km`:`${formatNumber(e.distanceM)} m`} del punto · radio ${e.radiusM==null?e.radiusM:formatNumber(e.radiusM)} m`};
/** Alertas que se registran pero no se muestran: GALLERY (foto elegida de la galería) y SUSPECTED_REUSE (el mismo archivo ya se usó en otra ejecución). */
const shown=(flags:string[]|undefined)=>(flags??[]).filter(f=>f in FLAGS);
const PENDING=new Set(['QUEUED_FOR_VISINT','ERROR_RETRYABLE']);
const errorText=(e:unknown)=>describeError(e);
const when=(iso:string)=>formatDateTime(iso);
const whenParts=(iso:string)=>{const d=new Date(iso);return {date:formatShortDate(d),time:formatTime(iso)}};

/** Veredicto de VISINT: lo decide VISINT (PASS/FAIL/ERROR); Comando solo lo muestra. */
function verdict(review:Review|null):{label:string;tone:string;hint:string}{
 if(!review)return {label:'Sin VISINT',tone:'none',hint:'Esta tarea no tiene validación visual configurada.'};
 const face=review.validationType==='FACE';
 if(review.validationType==='UNIFORM'){
  if(review.status==='PASSED')return {label:'Cumple',tone:'good',hint:'El uniforme y la presentación del agente cumplen.'};
  if(review.status==='FAILED')return review.reasonCode==='HUMAN_REVIEW_REQUIRED'?{label:'Para revisar',tone:'warn',hint:'VISINT encontró algo dudoso: debe revisarlo una persona.'}:{label:'No cumple',tone:'bad',hint:'Algún punto del uniforme o de la presentación no cumple.'};
  if(review.status==='ERROR_FINAL'&&review.result==='ERROR'&&review.reasonCode)return {label:'No se pudo inspeccionar',tone:'warn',hint:visintReasonExplanation(review.reasonCode,'UNIFORM')};
 }
 switch(review.status){
  case 'PASSED':return {label:'Cumple',tone:'good',hint:face?'El rostro del agente coincide con su foto registrada en DHO.':'La foto del agente coincide con la foto estándar.'};
  case 'FAILED':return {label:'No cumple',tone:'bad',hint:face?'El rostro del agente no coincide con su foto registrada en DHO.':'La foto del agente no coincide con la foto estándar.'};
  case 'QUEUED_FOR_VISINT':return {label:'En revisión',tone:'info',hint:'VISINT está analizando la foto. Se actualiza solo.'};
  case 'ERROR_RETRYABLE':return {label:'Reintentando',tone:'warn',hint:'VISINT no respondió; se reintentará automáticamente.'};
  default:return review.result==='ERROR'?{label:'VISINT no pudo evaluar',tone:'warn',hint:'VISINT recibió la foto pero no logró emitir un veredicto.'}:{label:'VISINT no disponible',tone:'warn',hint:'No fue posible contactar a VISINT.'};
 }
}
function VerdictIcon({tone,size}:{tone:string;size:number}){
 return tone==='good'?<CheckCircle2 size={size}/>:tone==='bad'?<XCircle size={size}/>:tone==='none'?<Ban size={size}/>:tone==='warn'?<AlertTriangle size={size}/>:<Clock3 size={size}/>;
}
function Verdict({review}:{review:Review|null}){
 const v=verdict(review);
 return <span className={`opr-pill ${v.tone}`}><VerdictIcon tone={v.tone} size={13}/>{v.label}</span>;
}
function Img({load,alt,className}:{load:()=>Promise<Blob>;alt:string;className?:string}){
 const [url,setUrl]=useState('');
 useEffect(()=>{let u='';let live=true;load().then(b=>{if(live){u=URL.createObjectURL(b);setUrl(u)}}).catch(()=>{});return()=>{live=false;if(u)URL.revokeObjectURL(u)}},[]);
 return url?<img src={url} alt={alt} className={className}/>:<div className={`opr-img-loading ${className??''}`}/>;
}

/**
 * Rostro (VISINT FACE): la referencia es la foto del agente en DHO. Comando no la guarda: se consulta en vivo y se compara su huella
 * con la de la foto que se envió a VISINT, para avisar si DHO la cambió después de la validación.
 */
function FaceReference({executionId,reviewedSha}:{executionId:string;reviewedSha:string|null}){
 const [url,setUrl]=useState('');const [error,setError]=useState('');const [same,setSame]=useState<boolean|null>(null);
 useEffect(()=>{let u='';let live=true;
  api.operationFaceReference(executionId).then(async blob=>{
   if(!live)return;u=URL.createObjectURL(blob);setUrl(u);
   if(reviewedSha&&crypto?.subtle){const digest=await crypto.subtle.digest('SHA-256',await blob.arrayBuffer());
    const hex=Array.from(new Uint8Array(digest)).map(b=>b.toString(16).padStart(2,'0')).join('');if(live)setSame(hex===reviewedSha.toLowerCase())}
  }).catch(e=>{if(!live)return;let message='No se pudo consultar la foto en DHO.';
   if(e instanceof ApiError){const server=serverMessage(e);if(server)message=server;else if(e.status===404)message='DHO no tiene una fotografía del agente.'}
   setError(message)});
  return()=>{live=false;if(u)URL.revokeObjectURL(u)}},[executionId,reviewedSha]);
 return <figure>
  <figcaption><span><User size={14}/>Foto en DHO</span>{same===false&&<em className="opr-flag">Cambió después de la validación</em>}</figcaption>
  <div className="opr-frame">{url?<img src={url} alt="Foto del agente en DHO" className="opr-big"/>:error?<div className="opr-img-empty"><User size={22}/>{error}</div>:<div className="opr-img-loading opr-big"/>}</div>
  <p className="opr-std-notes">{same===false
   ?'La foto actual de DHO no es la misma que se envió a VISINT: el resultado se calculó con la foto anterior.'
   :'Referencia de la validación: la foto del agente registrada en DHO. Se consulta en vivo y no se guarda en SGI: Comando.'}</p>
 </figure>;
}

/** Barra de coincidencia: puntaje de VISINT frente al umbral configurado (0–1). */
function ScoreMeter({score,threshold}:{score:number|null;threshold:number}){
 const pct=(n:number)=>`${Math.max(0,Math.min(1,n))*100}%`;
 const below=score!=null&&score<threshold;
 return <div className={`opr-meter${below?' below':''}${score==null?' no-score':''}`}>
    <div className="opr-meter-head"><span>Coincidencia</span><strong>{score!=null?formatPercent(Math.round(score*100)):'Sin comparar'}</strong></div>
  <div className="opr-meter-track">{score!=null&&<i className="opr-meter-fill" style={{width:pct(score)}}/>}<b className="opr-meter-mark" style={{left:pct(threshold)}}/></div>
    <div className="opr-meter-foot"><span>Umbral mínimo {formatPercent(Math.round(threshold*100))}</span>{threshold<=0.4&&<em>umbral bajo</em>}</div>
 </div>;
}

export default function OperationPage({point,onBack}:{point:Point;onBack:()=>void}){
 const [pageSize,setPageSize]=useState(PAGE_SIZE);
 const loadRevision=useRef(0);
 const [rows,setRows]=useState<Row[]>([]);const [total,setTotal]=useState(0);const [counts,setCounts]=useState<ExecutionCounts>(EMPTY_COUNTS);const [page,setPage]=useState(0);const [error,setError]=useState('');const [loading,setLoading]=useState(true);
 const [openId,setOpenId]=useState('');const [detail,setDetail]=useState<Detail|null>(null);const [selected,setSelected]=useState('');
 const [photo,setPhoto]=useState(0);const [filter,setFilter]=useState('all');const [retrying,setRetrying]=useState(false);
 const load=useCallback(async()=>{
  const revision=++loadRevision.current;
  try{
   const result:{items:Row[];total:number;page:number;size:number;counts:ExecutionCounts}=await api.operationExecutions(point.pointId,page,pageSize,filter);
   if(revision!==loadRevision.current)return;
   setRows(result.items);setTotal(result.total);setCounts(result.counts);setPage(current=>current===result.page?current:result.page);setError('');
  }catch(e){if(revision===loadRevision.current)setError(errorText(e))}
  finally{if(revision===loadRevision.current)setLoading(false)}
 },[point.pointId,page,pageSize,filter]);
 const selectFilter=(key:string)=>{setLoading(true);setPage(0);setFilter(current=>current===key?'all':key)};
 const changePage=(next:number)=>{setLoading(true);setPage(next)};
 const loadDetail=(id:string)=>api.operationExecution(id).then((d:Detail)=>{setDetail(d);setSelected(s=>s&&d.standards.some(x=>x.id===s)?s:d.review?.matchedStandardImageId??d.standards[0]?.id??'')}).catch(e=>setError(errorText(e)));
 useEffect(()=>{void load();return()=>{loadRevision.current++}},[load]);
 useEffect(()=>{
  const pending=counts.pending>0||(!!detail?.review&&PENDING.has(detail.review.status));
  if(!pending)return;
  const t=setInterval(()=>{void load();if(openId)void loadDetail(openId)},OPERATION_PAGE_POLL_MS);
  return()=>clearInterval(t);
 },[counts.pending,detail,openId,load]);
 useEffect(()=>{if(!openId)return;const k=(e:KeyboardEvent)=>{if(e.key==='Escape')close()};window.addEventListener('keydown',k);return()=>window.removeEventListener('keydown',k)},[openId]);
 const open=(id:string)=>{setOpenId(id);setDetail(null);setPhoto(0);void loadDetail(id)};
 const close=()=>{setOpenId('');setDetail(null)};
 const retry=async()=>{if(!detail?.review)return;setRetrying(true);try{await api.retryVisualReview(detail.review.id);await loadDetail(detail.row.id);await load()}catch(e){setError(errorText(e))}finally{setRetrying(false)}};
 const visible=rows;
 const kpis=[
  {key:'all',label:'Ejecuciones',value:counts.total,tone:'',icon:<Layers size={18}/>},
  {key:'PASSED',label:'Cumplen',value:counts.passed,tone:'good',icon:<CheckCircle2 size={18}/>},
  {key:'FAILED',label:'No cumplen',value:counts.failed,tone:'bad',icon:<XCircle size={18}/>},
  {key:'PENDING',label:'En revisión',value:counts.pending,tone:'info',icon:<Clock3 size={18}/>},
  {key:'ERROR_FINAL',label:'Error VISINT',value:counts.errorFinal,tone:'warn',icon:<AlertTriangle size={18}/>},
  {key:'NONE',label:'Sin VISINT',value:counts.withoutReview,tone:'none',icon:<Ban size={18}/>},
 ];

 const ev=detail?.evidences[Math.min(photo,(detail?.evidences.length??1)-1)];
 const baseVerdict=detail?verdict(detail.review):null;
 /** Si VISINT rechazó la foto por calidad, nunca llegó a compararla: lo decimos en vez de «no coincide». */
 const qualityFail=!!detail?.review&&detail.review.validationType!=='UNIFORM'&&detail.review.status==='FAILED'&&detail.review.matchScore==null&&!!detail.review.reasonCode&&detail.review.reasonCode!=='FAIL_NO_MATCH';
 const v=baseVerdict&&qualityFail?{...baseVerdict,hint:`VISINT rechazó la foto por calidad: ${REASONS[detail!.review!.reasonCode!]??visintReasonExplanation(detail!.review!.reasonCode,detail!.review!.validationType)} No llegó a compararla con ${detail!.review!.validationType==='FACE'?'la foto registrada en DHO':detail!.review!.validationType==='CREDENTIAL'?'el modelo del documento':'la foto estándar'}.`}:baseVerdict;
 const std=detail?.standards.find(x=>x.id===selected);
 const isMatch=!!selected&&selected===detail?.review?.matchedStandardImageId;
 const canRetry=!!detail?.review&&(detail.review.status==='ERROR_FINAL'||detail.review.status==='ERROR_RETRYABLE');
 const steps=detail?.review?[
  {icon:<ShieldCheck size={14}/>,label:'Recibida',at:detail.review.createdAt},
  {icon:<Send size={14}/>,label:'Enviada a VISINT',at:detail.review.requestedAt},
  {icon:<ScanSearch size={14}/>,label:'Veredicto',at:detail.review.reviewedAt},
 ]:[];

 return <div className="services-v01 opr-page nov-page cj-pilot ux-remaining-pilot">
  <div className="opr-title"><div><h1 id="cj-page-title" tabIndex={-1}>Operación · {point.pointName}</h1><span>{point.clientName} · {point.companyName} · Tareas con foto (Patrullas, Consignas, Bitácora, Relevo) y validación visual (VISINT)</span></div><button type="button" onClick={()=>void load()}><RefreshCw size={14}/>Actualizar</button></div>
  <div className="ux-operation-kpis">{kpis.map(k=><button key={k.key} type="button" className={`${k.tone}${filter===k.key?' active':''}`} onClick={()=>selectFilter(k.key)} aria-pressed={filter===k.key}>
      <i>{k.icon}</i><div><small>{k.label}</small><strong>{formatNumber(k.value)}</strong></div></button>)}</div>
  {error&&<div className="ser-error"><AlertTriangle size={16}/><span>{error}</span><button type="button" onClick={()=>setError('')}>Cerrar</button></div>}
  <section className="ser-table-card"><div className="opr-table-wrap"><DataTable caption="Tareas con foto del punto" className="opr-table"
    rows={visible} getRowId={r => r.id}
    emptyMessage={counts.total?'No hay ejecuciones con este estado.':'Todavía no hay Hitos ejecutados en este Punto.'}
    loadingMessage={loading?'Cargando…':undefined}
    emptyAction={counts.total?{label:'Ver todas',onClick:()=>selectFilter('all')}:undefined}
    rowClassName={r => r.id===openId?'selected':''}
    onRowClick={(r, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); open(r.id); }}
    columns={[
      {id: "date", header: "Fecha", cell: r => {
        const executed=whenParts(r.executedAt);
        return <button type="button" className="cj-data-table__row-action"
          aria-label={`Ver ejecución de ${taskLabel(r)} · ${executed.date} ${executed.time}`} aria-haspopup="dialog"
          aria-expanded={r.id===openId} onClick={()=>open(r.id)}>
          <span className="opr-when"><b>{executed.date}</b><small>{executed.time}</small></span>
        </button>;
      }},
      {id: "task", header: "Tarea", cell: r => <><em className={`opr-module ${r.module.toLowerCase()}`}>{MODULES[r.module]??r.module}</em><strong>{taskLabel(r)}</strong><small>{r.postCode}{r.captureNo>1&&` · Captura ${r.captureNo}`}</small></>},
      {id: "protocol", header: "Protocolo", cell: r => <>{r.protocolCode}{r.protocolVersion>0&&` v${r.protocolVersion}`}<small>{[r.groupCode,r.groupName].filter(Boolean).join(' ')}</small></>},
      {id: "agent", header: "Agente", cell: r => r.employeeName},
      {id: "photos", header: "Fotos", cell: r => <div className="opr-thumbs">{r.evidenceIds.slice(0,3).map(id=><Img key={id} load={()=>api.operationEvidenceImage(id)} alt="" className="opr-thumb"/>)}{r.evidenceIds.length>3&&<span>+{r.evidenceIds.length-3}</span>}</div>},
      {id: "visint", header: "VISINT", cell: r => <Verdict review={r.review}/>},
      {id: "alerts", header: "Alertas", cell: r => shown(r.flags).map(f=><em key={f} className="opr-flag"><MapPin size={10}/>{FLAGS[f]??f}</em>)}
    ]}/></div><TablePagination total={total} page={page} size={pageSize} onChange={changePage} loading={loading} onSizeChange={size=>{setLoading(true);setPageSize(size);setPage(0)}}/></section>

  {openId&&<div className="opr-drawer-backdrop" onMouseDown={e=>{if(e.target===e.currentTarget)close()}}><aside className="opr-drawer" role="dialog" aria-modal="true" aria-label="Resultado de VISINT">
   <div className="opr-drawer-head">
    <div>
     {detail&&<em className={`opr-module ${detail.row.module.toLowerCase()}`}>{MODULES[detail.row.module]??detail.row.module}</em>}
     <h3>{detail?taskLabel(detail.row)||'Tarea':'Cargando…'}</h3>
     {detail&&<ul className="opr-meta"><li><User size={13}/>{detail.row.employeeName}</li><li><MapPin size={13}/>{detail.row.postCode}{detail.row.postName&&` · ${detail.row.postName}`}</li><li><CalendarClock size={13}/>{when(detail.row.executedAt)}</li></ul>}
    </div>
    <button type="button" className="ser-assignment-close" onClick={close} aria-label="Cerrar"><X size={20}/></button>
   </div>
   {!detail&&<div className="opr-drawer-body"><div className="opr-skeleton hero"/><div className="opr-skeleton-row"><div className="opr-skeleton"/><div className="opr-skeleton"/></div></div>}
   {detail&&v&&<div className="opr-drawer-body">
    <section className={`opr-verdict ${v.tone}`}>
     <div className="opr-verdict-main">
      <span className="opr-verdict-icon"><VerdictIcon tone={v.tone} size={26}/></span>
      <div><small>Resultado VISINT</small><strong>{v.label}</strong><p>{v.hint}</p></div>
     </div>
     {detail.review?.matchThreshold!=null&&<ScoreMeter score={detail.review.matchScore} threshold={detail.review.matchThreshold}/>}
     {canRetry&&<div className="opr-verdict-foot">
      <button type="button" onClick={()=>void retry()} disabled={retrying}><RefreshCw size={13} className={retrying?'spin':''}/>{retrying?'Reintentando…':'Reintentar VISINT'}</button>
     </div>}
    </section>

    {detail.review?.lastError&&<div className="opr-note warn"><AlertTriangle size={15}/><div><small>Último error · {detail.review.attempts} {detail.review.attempts===1?'intento':'intentos'}</small><p>{detail.review.lastError}</p></div></div>}
    {detail.observation&&<div className="opr-note"><User size={15}/><div><small>Observación del agente</small><p>{detail.observation}</p></div></div>}

    <div className="opr-compare">
     <figure>
      <figcaption><span><Camera size={14}/>Foto del agente{detail.evidences.length>1&&<b>{photo+1}/{detail.evidences.length}</b>}</span></figcaption>
      <div className="opr-frame">{ev?<Img key={ev.id} load={()=>api.operationEvidenceImage(ev.id)} alt="Foto del agente" className="opr-big"/>:<div className="opr-img-empty"><Camera size={22}/>Sin foto</div>}</div>
      {ev&&<div className="opr-tags">{ev.capturedAt&&<span><Clock3 size={11}/>{when(ev.capturedAt)}</span>}{(()=>{const d=distance(ev);return d&&<em className={`opr-distance${d.out?' out':''}`}><MapPin size={11}/>{d.text}</em>})()}{shown(ev.flags).map(f=><em key={f} className="opr-flag">{FLAGS[f]??f}</em>)}</div>}
      {detail.evidences.length>1&&<div className="opr-strip">{detail.evidences.map((e,i)=><button type="button" key={e.id} className={i===photo?'selected':''} onClick={()=>setPhoto(i)} aria-label={`Foto ${i+1}`}><Img load={()=>api.operationEvidenceImage(e.id)} alt="" className="opr-strip-img"/></button>)}</div>}
     </figure>
     {detail.review?.validationType==='UNIFORM'?<PorteDetail executionId={detail.row.id} key={detail.review.reviewedAt??''}/>:detail.review?.validationType==='FACE'?<FaceReference executionId={detail.row.id} reviewedSha={detail.review.referenceSha256??null}/>:
     <figure className={isMatch?'match':''}>
      <figcaption><span><Images size={14}/>Foto estándar{std&&<b>#{std.position}</b>}</span>{isMatch&&<em className="opr-match"><CheckCircle2 size={11}/>Coincide</em>}</figcaption>
      <div className="opr-frame">{selected?<Img key={selected} load={()=>api.operationStandardImage(detail.row.id,selected)} alt="Foto estándar" className="opr-big"/>:<div className="opr-img-empty"><Images size={22}/>Sin foto estándar</div>}</div>
      {detail.standardNotes&&<p className="opr-std-notes">{detail.standardNotes}</p>}
      {detail.standards.length>1&&<div className="opr-strip">{detail.standards.map(x=><button type="button" key={x.id} className={`${x.id===selected?'selected':''}${x.id===detail.review?.matchedStandardImageId?' match':''}`} onClick={()=>setSelected(x.id)} title={`Estándar ${x.position}`}>
       <Img load={()=>api.operationStandardImage(detail.row.id,x.id)} alt="" className="opr-strip-img"/><span>#{x.position}</span>{x.id===detail.review?.matchedStandardImageId&&<i><CheckCircle2 size={11}/></i>}</button>)}</div>}
     </figure>}
    </div>

    {steps.length>0&&<section className="opr-steps"><small>Seguimiento</small><ol>{steps.map(s=><li key={s.label} className={s.at?'done':''}><span>{s.icon}</span><div><b>{s.label}</b><small>{s.at?when(s.at):'Pendiente'}</small></div></li>)}</ol></section>}
   </div>}
  </aside></div>}
 </div>;
}
