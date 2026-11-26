import DataTable from '../ui/DataTable';
import {useCallback, useEffect, useMemo, useState} from 'react';
import {AlertTriangle, CheckCircle2, ChevronRight, Gavel, RefreshCw, Trash2, X} from 'lucide-react';
import {api} from '../api';
import SidePanel from '../ui/SidePanel';

type SanctionStatus='PENDING_APPROVAL'|'APPROVED'|'REJECTED'|'REGISTERED'|'IMPUGNED'|'FIRM'|'ANNULLED';
type Severity='LOW'|'MEDIUM'|'HIGH';
type SanctionRow={id:string;originType:'SUPERVISION'|'INCIDENT'|'SYSTEM';originId:string;status:SanctionStatus;severity:Severity;description:string;
  occurredAt:string;createdAt:string;employeeId:string;employeeName:string;emitterName:string;companyId:string;companyName:string|null;
  clientName:string|null;pointName:string|null;postName:string|null;impugnable:boolean;impugnationDueAt:string|null;deliveryStatus:string;
  approvedBy:string|null;approvedAt:string|null;reviewComment:string|null;imageCount:number;
  deliveryLastError:string|null;deliveryAttempts:number;deliverySentAt:string|null;deliveryIssue:boolean};
type HistoryRow={action:string;previousStatus:string|null;resultingStatus:string;actor:string;actorRole:string;comment:string|null;createdAt:string};

type Filter='PENDING_APPROVAL'|'ALL'|'LOW_MEDIUM'|'HIGH'|'ISSUES';

const severityLabel:Record<Severity,string>={LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'};
const severityClass:Record<Severity,string>={LOW:'finding',MEDIUM:'vulnerability',HIGH:'incident'};
/** Mismos estados que Novedades; Impugnada queda aparte. El estado real (y el de DHO) sigue en la base. */
const statusLabel:Record<SanctionStatus,string>={PENDING_APPROVAL:'Pendiente',APPROVED:'Aprobada',REJECTED:'Descartada',
  REGISTERED:'Confirmada',IMPUGNED:'Impugnada',FIRM:'Finalizado',ANNULLED:'Descartada'};
const statusClass:Record<SanctionStatus,string>={PENDING_APPROVAL:'pending',APPROVED:'approved',REJECTED:'discarded',REGISTERED:'confirmed',
  IMPUGNED:'critical',FIRM:'finalized',ANNULLED:'discarded'};
const actionLabel:Record<string,string>={REGISTER:'Sanción registrada',APPROVE:'Sanción aprobada',REJECT:'Sanción rechazada',DHO_STATUS:'Estado informado por RRHH',
  SYSTEM_DETECT:'Falta detectada por el sistema',AUTO_FIRM:'Firme por vencimiento del plazo'};
const deliveryLabel:Record<string,string>={NOT_REQUIRED:'No requiere envío',PENDING:'Pendiente de envío',SENT:'Enviada',FAILED:'Envío fallido'};
/** Motivo legible del último intento de envío a RRHH (DHO). */
const deliveryError=(code:string|null)=>!code?'—':code==='AGENT_PERSONA_ID_MISSING'?'El agente no tiene persona_id de DHO; se reintenta cuando llegue en la ficha.'
  :code==='MAX_ATTEMPTS_REACHED'?'Se agotaron los reintentos.':code.startsWith('DHO_REJECTED')?`RRHH rechazó el registro${code.slice(12)}.`
  :code==='INVALID_LOCAL_PAYLOAD'?'Datos incompletos para enviar (punto o criticidad).':code==='TRANSPORT_TIMEOUT'?'RRHH no respondió a tiempo; se reintenta.'
  :code.startsWith('DHO_HTTP_')?`RRHH respondió HTTP ${code.slice(9)}.`:code;
const originLabel=(o:SanctionRow['originType'])=>o==='SUPERVISION'?'Supervisión':o==='INCIDENT'?'Incidente':'Sistema';
const fmt=(value:string|null)=>value?new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value)):'—';

function apiMessage(error:unknown,fallback:string){
  const body=(error as {body?:string})?.body;
  if(body){try{const parsed=JSON.parse(body);return parsed.message||parsed.error||fallback}catch{return body}}
  return fallback;
}

/**
 * Sanciones de Supervisión e Incidentes.
 * mode="review" (Novedades): las Graves esperan aquí la decisión de Coordinador o Asistente.
 * mode="monitor" (Consola): solo seguimiento del estado, sin decisiones.
 */
export function SanctionReviewPanel({canReview,mode='review'}:{canReview:boolean;mode?:'review'|'monitor'}){
  const monitor=mode==='monitor';
  const [filter,setFilter]=useState<Filter>(monitor?'ALL':'PENDING_APPROVAL');
  const [rows,setRows]=useState<SanctionRow[]>([]);
  const [loading,setLoading]=useState(false);
  const [loadError,setLoadError]=useState('');
  const [notice,setNotice]=useState('');
  const [selected,setSelected]=useState<SanctionRow|null>(null);
  const [history,setHistory]=useState<HistoryRow[]>([]);
  const [images,setImages]=useState<string[]|null>(null);
  const [comment,setComment]=useState('');
  const [busy,setBusy]=useState(false);
  const [modalError,setModalError]=useState('');

  const load=useCallback(async()=>{
    setLoading(true);
    setLoadError('');
    try{
      const list=await api.sanctions(filter==='PENDING_APPROVAL'?filter:undefined) as SanctionRow[];
      setRows(filter==='LOW_MEDIUM'?list.filter(r=>r.severity!=='HIGH'):filter==='HIGH'?list.filter(r=>r.severity==='HIGH')
        :filter==='ISSUES'?list.filter(r=>r.deliveryIssue):list);setLoadError('')}
    catch{setRows([]);setLoadError('No fue posible consultar las sanciones.')}
    finally{setLoading(false)}
  },[filter]);
  useEffect(()=>{void load()},[load]);

  useEffect(()=>{
    if(!selected){setHistory([]);setImages(null);return}
    let live=true;const urls:string[]=[];
    void api.sanction(selected.id).then(detail=>{if(live)setHistory(detail.history as HistoryRow[])}).catch(()=>{if(live)setModalError('No fue posible consultar la trazabilidad de la sanción.')});
    if(selected.imageCount>0){
      void Promise.all(Array.from({length:selected.imageCount},(_,i)=>api.sanctionImage(selected.id,i+1).then(blob=>{const url=URL.createObjectURL(blob);urls.push(url);return url}).catch(()=>null)))
        .then(list=>{if(live)setImages(list.filter((x):x is string=>!!x))});
    }else setImages([]);
    return ()=>{live=false;urls.forEach(u=>URL.revokeObjectURL(u))};
  },[selected]);

  const pending=useMemo(()=>rows.filter(r=>r.status==='PENDING_APPROVAL').length,[rows]);
  const issues=useMemo(()=>rows.filter(r=>r.deliveryIssue).length,[rows]);

  function open(row:SanctionRow){setSelected(row);setComment('');setModalError('')}
  function close(){setSelected(null);setComment('');setModalError('')}

  async function decide(kind:'approve'|'reject'){
    if(!selected)return;
    if(kind==='reject'&&!comment.trim()){setModalError('Para rechazar la sanción debe ingresar un comentario.');return}
    setBusy(true);setModalError('');
    try{
      const result=kind==='approve'?await api.approveSanction(selected.id,comment):await api.rejectSanction(selected.id,comment);
      setNotice(result.message);close();await load();
    }catch(error){setModalError(apiMessage(error,kind==='approve'?'No fue posible aprobar la sanción.':'No fue posible rechazar la sanción.'))}
    finally{setBusy(false)}
  }

  const reviewable=selected?.status==='PENDING_APPROVAL'&&canReview;

  return <>
    <div className="nov-rule-note"><Gavel size={15}/><span>{monitor
      ?'Seguimiento de sanciones de Supervisión, Incidentes y faltas detectadas por el sistema. Toda sanción aprobada se envía a RRHH; cuando RRHH la registra, el agente la ve en CM Conmigo y tiene el plazo de impugnación para impugnarla. Si no la impugna, queda firme sola. Las Graves primero se aprueban o rechazan en Novedades › Sanciones.'
      :'Las sanciones Graves requieren la aprobación de un Coordinador o Asistente. Al aprobarlas se envían a RRHH y, cuando RRHH las registra, el agente tiene el plazo de impugnación para impugnarlas en CM Conmigo; al rechazarlas el proceso termina.'}</span></div>
    <div className="nov-actions">
      {monitor?<>
        <button type="button" className={filter==='ALL'?'primary':''} onClick={()=>setFilter('ALL')}>Todas</button>
        <button type="button" className={filter==='LOW_MEDIUM'?'primary':''} onClick={()=>setFilter('LOW_MEDIUM')}>Leve y Media</button>
        <button type="button" className={filter==='HIGH'?'primary':''} onClick={()=>setFilter('HIGH')}>Graves</button>
        <button type="button" className={filter==='ISSUES'?'primary':''} onClick={()=>setFilter('ISSUES')}>Con problemas de envío</button>
      </>:<>
      <button type="button" className={filter==='PENDING_APPROVAL'?'primary':''} onClick={()=>setFilter('PENDING_APPROVAL')}>Pendientes de revisión</button>
      <button type="button" className={filter==='ALL'?'primary':''} onClick={()=>setFilter('ALL')}>Todas</button>
      <button type="button" className={filter==='ISSUES'?'primary':''} onClick={()=>setFilter('ISSUES')}>Con problemas de envío</button></>}
      <button type="button" onClick={()=>void load()} disabled={loading}><RefreshCw size={16}/>Actualizar</button>
    </div>
    {notice&&<div className="cns-action-notice"><CheckCircle2 size={16}/><span>{notice}</span><button type="button" onClick={()=>setNotice('')} aria-label="Cerrar mensaje"><X size={14}/></button></div>}

    <div className="nov-results-card">
      <div className="nov-results-head"><h3>Sanciones ({rows.length})</h3><span>{filter==='PENDING_APPROVAL'?`${pending} pendientes de revisión`:filter==='ISSUES'?`${issues} sin llegar a RRHH`:'Ordenado por fecha más reciente'}</span></div>
      <div className="nov-table-wrap"><DataTable caption="Sanciones" className="nov-table"
        rows={rows} getRowId={row => row.id}
        emptyMessage={filter==='PENDING_APPROVAL'?'No hay sanciones pendientes de revisión.':filter==='ISSUES'?'No hay sanciones con problemas de envío a RRHH.':'No hay sanciones registradas en su alcance.'}
        loadingMessage={loading&&!rows.length?'Cargando sanciones…':undefined}
        error={loadError||undefined} onRetry={()=>void load()}
        rowClassName={row => row.status==='PENDING_APPROVAL'?'critical':''}
        onRowClick={(row, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); open(row); }}
        columns={[
          {id: "severity", header: "Criticidad", cell: row => <span className={`nov-type ${severityClass[row.severity]}`}>{severityLabel[row.severity]}</span>},
          {id: "origin", header: "Origen", cell: row => originLabel(row.originType)},
          {id: "employee", header: "Agente", cell: row => <strong>{row.employeeName}</strong>},
          {id: "description", header: "Descripción", cell: row => <strong>{row.description.length>54?`${row.description.slice(0,54)}…`:row.description}</strong>},
          {id: "point", header: "Punto / Puesto", cell: row => <><strong>{row.pointName??'—'}</strong><small>{row.postName??''}</small></>},
          {id: "emitter", header: "Registrada por", cell: row => row.emitterName},
          {id: "date", header: "Fecha / Hora", cell: row => fmt(row.occurredAt)},
          {id: "status", header: "Estado", cell: row => <><span className={`nov-status ${statusClass[row.status]}`}>{statusLabel[row.status]}</span>
            {row.deliveryIssue&&<small className="nov-delivery-issue" title={deliveryError(row.deliveryLastError)}><AlertTriangle size={12}/>{deliveryLabel[row.deliveryStatus]??row.deliveryStatus}</small>}</>},
          {id: "view", header: "Detalle", cell: row => <button type="button" onClick={e=>{e.stopPropagation();open(row)}}>Ver <ChevronRight size={13}/></button>}
        ]}/></div>
    </div>

    {selected&&<SidePanel id="sanction-detail" mode="modal" size="lg" title={`Sanción ${severityLabel[selected.severity]} · ${selected.employeeName}`} description={`${originLabel(selected.originType)} registrada por ${selected.emitterName}`} onClose={()=>{if(!busy)close()}} actions={<>
      {reviewable&&<button type="button" className="cj-side-panel__danger" disabled={busy} onClick={()=>void decide('reject')}><Trash2 size={15} aria-hidden="true"/>Rechazar</button>}
      {reviewable&&<button type="button" className="cj-side-panel__primary" disabled={busy} onClick={()=>void decide('approve')}><CheckCircle2 size={15} aria-hidden="true"/>Aprobar</button>}
    </>}>
      <div className="nov-detail-stack">
      <div className="nov-edit-grid three">
        <Readonly label="Criticidad" value={severityLabel[selected.severity]}/>
        <Readonly label="Estado" value={statusLabel[selected.status]}/>
        <Readonly label="Impugnable" value={!selected.impugnable?'No':selected.impugnationDueAt?`Sí, hasta ${fmt(selected.impugnationDueAt)}`:'Sí, el plazo corre desde que RRHH la registra'}/>
      </div>
      <div className="nov-edit-grid three">
        <Readonly label="Envío a RRHH" value={`${deliveryLabel[selected.deliveryStatus]??selected.deliveryStatus}${selected.deliveryAttempts?` · ${selected.deliveryAttempts} intento(s)`:''}`}/>
        <Readonly label="Enviada el" value={fmt(selected.deliverySentAt)}/>
        <Readonly label="Último error de envío" value={deliveryError(selected.deliveryLastError)}/>
      </div>
      {selected.deliveryIssue&&<div className="nov-validation"><AlertTriangle size={16}/>Esta sanción no ha llegado a RRHH: {deliveryError(selected.deliveryLastError)}</div>}
      <div className="nov-edit-grid three">
        <Readonly label="Compañía" value={selected.companyName??'—'}/>
        <Readonly label="Cliente" value={selected.clientName??'—'}/>
        <Readonly label="Fecha del hecho" value={fmt(selected.occurredAt)}/>
      </div>
      <div className="nov-edit-grid two">
        <Readonly label="Punto" value={selected.pointName??'—'}/>
        <Readonly label="Puesto" value={selected.postName??'—'}/>
      </div>
      <label className="nov-modal-field"><span>Descripción / fundamento</span><div className="nov-readonly-copy">{selected.description}</div></label>
      <div className="nov-photo-block"><div className="nov-section-title"><strong>Evidencia de la sanción</strong></div>
        {selected.imageCount===0?<span className="sup-note">Sin imágenes adjuntas.</span>
          :images===null?<span className="sup-note">Cargando imágenes…</span>
          :images.length?<div className="sup-sanction-images">{images.map((u,i)=><img key={u} src={u} alt={`Imagen ${i+1} de la sanción`}/>)}</div>
          :<span className="sup-note">No fue posible cargar las imágenes.</span>}
      </div>
      <div className="nov-audit"><h4>Historial / Trazabilidad</h4>{history.map((event,i)=><article key={`${event.createdAt}-${i}`}><i/><div><strong>{actionLabel[event.action]??event.action}</strong><span>{fmt(event.createdAt)} · {event.actor}</span>{event.comment&&<small>{event.comment}</small>}</div></article>)}{!history.length&&<small>Sin movimientos registrados.</small>}</div>
      {reviewable
        ?<label className="nov-modal-field"><span>Comentario de revisión</span><textarea value={comment} maxLength={1000} onChange={e=>setComment(e.target.value)} placeholder="Opcional para aprobar; obligatorio para rechazar."/></label>
        :<label className="nov-modal-field"><span>Comentario de revisión</span><div className={`nov-readonly-copy${selected.reviewComment?'':' empty'}`}>{selected.reviewComment||'Sin revisión registrada.'}</div></label>}
      {selected.status==='PENDING_APPROVAL'&&!canReview&&<div className="nov-publication confirmed"><CheckCircle2 size={16}/><span>Pendiente de aprobación por Asistente de Operaciones o Coordinador de Compañía.</span></div>}
      {selected.status==='REJECTED'&&<div className="nov-publication discarded"><Trash2 size={16}/><span>Rechazada: no se envía a RRHH.</span></div>}
      {modalError&&<div className="nov-modal-error"><AlertTriangle size={15}/>{modalError}</div>}
      </div>
    </SidePanel>}
  </>;
}

function Readonly({label,value}:{label:string;value:string}){return <label className="nov-modal-field"><span>{label}</span><input value={value} disabled/></label>}
