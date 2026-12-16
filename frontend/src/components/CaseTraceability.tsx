import {useCallback,useEffect,useRef,useState} from 'react';
import {Send} from 'lucide-react';
import {api,type CaseEvent,type UatUser} from '../api';
import {errorMessage} from '../lib/errors';
import {formatDateTime} from '../lib/format';
import {visintReasonExplanation} from '../pages/visintReasonCodes';
import {RecordSection,RecordText,RecordTimeline} from '../ui/RecordView';
import PhraseSelect from './PhraseSelect';
import {Textarea} from '../ui/Field';
import {QuickPhrases,type AgentMessageKind} from './QuickPhrases';
import './CaseTraceability.css';

/** Quien puede enviar por Comunicación (mismos roles que el módulo); el servidor lo vuelve a validar. */
const CAN_MESSAGE:ReadonlySet<UatUser>=new Set<UatUser>(['presidente','ggeneral','dlatam','don','dnacional','dzonal','jregional','coord','asistente','monitor']);

/** Tipo de consigna del caso → sus cuatro mensajes pregrabados. */
export function agentMessageKind(trayType:string):AgentMessageKind{
  const t=trayType.toLowerCase();
  if(t.includes('relevo'))return 'AGENT_RELIEF';
  if(t.includes('patrulla')||t.includes('ronda'))return 'AGENT_PATROL';
  if(t.includes('bitácora')||t.includes('bitacora')||t.includes('acceso'))return 'AGENT_ACCESS';
  return 'AGENT_ADHOC';
}

/** Opción del selector que abre el campo de mensaje personalizado. */
const CUSTOM='__custom';

/** Cada cuánto se vuelve a pedir la trazabilidad mientras el detalle está abierto. */
const TRACE_REFRESH_MS=60_000;

const ORIGIN:Record<CaseEvent['origin'],string>={AUTOMATIC:'Automático',AGENT:'Agente (app)',MANUAL:'Manual'};

/**
 * COM-03 en el detalle de un caso de consigna:
 * <ul><li>Mensaje al agente: uno de los pregrabados de su tipo (selector) o uno personalizado; le llega por Comunicación a la app SGI Operador.</li>
 * <li>Trazabilidad (al final del detalle, con el formato de «Historial / Trazabilidad» de Novedades): cada cambio de estado con fecha y hora, usuario y acción (si aplica), y si fue automático, del agente o manual.</li></ul>
 * baseEvents: pasos que la fila ya conoce y el servidor no reconstruye (la ejecución de una consigna sin excepción).
 */
const REPORT_ACTION:Record<string,string>={CONFIRM:'Novedad confirmada',APPROVE:'Novedad aprobada',FINALIZE:'Novedad finalizada',DISCARD:'Novedad descartada'};

export default function CaseTraceability({part,onSent,history='case',reportId,caseId,trayType,employeeId,companyId,agentName,user,baseEvents=[],revision=0}:{
  /** message: el acordeón «Mensaje al agente»; trace: la trazabilidad, que cierra el detalle del caso. */
  part:'message'|'trace';
  /**
   * De dónde sale la trazabilidad: case = la arma el servidor (consignas: VISINT, incumplimientos y mensajes);
   * report = historial de la novedad del Operador (reportId), como en Novedades; local = solo los pasos que la fila conoce (baseEvents).
   */
  history?:'case'|'report'|'local';reportId?:string;
  /** Mensaje enviado: quien muestra la trazabilidad la vuelve a pedir. */
  onSent?:()=>void;
  caseId:string;trayType:string;employeeId?:string|null;companyId?:string|null;agentName?:string;user:UatUser;baseEvents?:CaseEvent[];
  /** Sube cuando el monitorista decide o genera el incidente con el detalle abierto: la trazabilidad se vuelve a pedir. */
  revision?:number;
}){
  const kind=agentMessageKind(trayType);
  const [events,setEvents]=useState<CaseEvent[]|null>(null);
  const [loadError,setLoadError]=useState('');
  const [text,setText]=useState('');
  const [choice,setChoice]=useState('');
  /** Lo escrito en «mensaje personalizado»: se conserva aunque se pruebe un pregrabado y se vuelva. */
  const [custom,setCustom]=useState('');
  const [managing,setManaging]=useState(false);
  const [catalogRevision,setCatalogRevision]=useState(0);
  const [phrases,setPhrases]=useState<{id:string;body:string}[]>([]);
  const [phrasesError,setPhrasesError]=useState('');
  const [busy,setBusy]=useState(false);
  const [notice,setNotice]=useState<{ok:boolean;text:string}|null>(null);
  const requestId=useRef(crypto.randomUUID());
  const canMessage=CAN_MESSAGE.has(user)&&!!employeeId&&!!companyId;
  const base=JSON.stringify(baseEvents);

  const load=useCallback(async()=>{
    setLoadError('');
    try{
      const server:CaseEvent[]=history==='local'?[]
        :history==='report'?(await api.operationalReportHistory(reportId??'')).map(event=>({at:event.createdAt?String(event.createdAt):null,
          state:REPORT_ACTION[String(event.action)]??'Novedad actualizada',actor:event.actor?String(event.actor):null,actorRole:event.actorRole?String(event.actorRole):null,
          action:null,detail:event.comment?String(event.comment):null,origin:'MANUAL' as const}))
        :await api.caseTimeline(caseId);
      const all=[...(JSON.parse(base) as CaseEvent[]),...server];
      all.sort((a,b)=>(a.at??'9999').localeCompare(b.at??'9999'));
      setEvents(all);
    }catch(e){setEvents(JSON.parse(base));setLoadError(errorMessage(e,{fallback:'No se pudo cargar la trazabilidad del caso.'}))}
  },[caseId,base,history,reportId]);

  useEffect(()=>{setEvents(null);setText('');setChoice('');setCustom('');setNotice(null);requestId.current=crypto.randomUUID();void load()},[load]);
  // Mensajes pregrabados del tipo de consigna (solo donde se escribe el mensaje).
  useEffect(()=>{
    if(part!=='message')return;
    let alive=true;setPhrasesError('');
    api.quickPhrases().then(all=>{if(alive)setPhrases(all?.[kind]??[])})
      .catch(e=>{if(alive)setPhrasesError(errorMessage(e,{fallback:'No se pudieron cargar los mensajes pregrabados; puede escribir uno personalizado.'}))});
    return()=>{alive=false};
  },[part,kind,catalogRevision]);
  function choose(value:string){
    setChoice(value);setNotice(null);
    setText(value===CUSTOM?custom:phrases.find(p=>p.id===value)?.body??'');
  }
  // Decisión o incidente con el panel abierto: recarga sin borrar el mensaje que se está eligiendo.
  const firstRevision=useRef(revision);
  useEffect(()=>{if(revision!==firstRevision.current)void load()},[revision,load]);
  // Con el detalle abierto la trazabilidad avanza sola: el relevo pasa de Pendiente a Tardío, a incumplimiento y a No efectuado con la hora.
  useEffect(()=>{
    if(part!=='trace'||history!=='case')return;
    const timer=window.setInterval(()=>{if(document.visibilityState==='visible')void load()},TRACE_REFRESH_MS);
    return()=>window.clearInterval(timer);
  },[part,history,load]);

  async function send(){
    if(!canMessage||!text.trim()||busy)return;
    setBusy(true);setNotice(null);
    try{
      await api.sendCaseMessage(caseId,{clientRequestId:requestId.current,employeeId:employeeId!,companyId:companyId!,phraseKind:kind,text:text.trim()});
      requestId.current=crypto.randomUUID();
      setNotice({ok:true,text:`Mensaje enviado a ${agentName||'el agente'} por la app SGI Operador.`});setText('');setChoice('');setCustom('');
      await load();onSent?.();
    }catch(e){setNotice({ok:false,text:errorMessage(e,{fallback:'No se pudo enviar el mensaje al agente.',conflict:'Este mensaje ya se envió al agente hace pocos minutos.'})})}
    finally{setBusy(false)}
  }

  const sent=(events??[]).filter(ev=>ev.state==='Mensaje al agente');
  const lastSent=sent.at(-1);
  const messageSummary=!employeeId?'Sin agente identificado'
    :events===null?'Cargando…'
    :lastSent?`${sent.length===1?'1 mensaje enviado':`${sent.length} mensajes enviados`} · último ${lastSent.at?formatDateTime(lastSent.at):'sin fecha'}`
    :'Ningún mensaje enviado';
  // Sección siempre a la vista: selector de mensajes pregrabados con la opción de escribir uno personalizado.
  if(part==='message')return CAN_MESSAGE.has(user)?<RecordSection title="Mensaje al agente por la app SGI Operador">
      {!employeeId
        ?<RecordText empty>El caso no tiene un agente identificado al que escribir.</RecordText>
        :<div className="case-trace__message">
          <p className="case-trace__hint">Elija un mensaje pregrabado o escriba uno personalizado para <strong className="case-trace__to">{agentName||'el agente'}</strong>. Le llega por la aplicación SGI Operador y queda en la trazabilidad del caso. {messageSummary}.</p>
          <PhraseSelect ariaLabel="Mensaje para el agente" placeholder="Seleccione un mensaje" value={choice} disabled={busy} onChange={choose}
            options={[...phrases.map(p=>({value:p.id,label:p.body})),{value:CUSTOM,label:'Escribir un mensaje personalizado…',action:true}]}/>
          {phrasesError&&<p className="case-trace__notice is-error" role="alert">{phrasesError}</p>}
          {choice===CUSTOM
            ?<Textarea label="Mensaje personalizado" value={text} maxLength={1000} disabled={busy} placeholder="Escriba el mensaje que recibirá el agente en la app SGI Operador."
              onChange={event=>{setText(event.target.value);setCustom(event.target.value);setNotice(null)}}/>
            :text.trim()&&<p className="case-trace__chosen"><strong>Mensaje elegido:</strong> {text.trim()}</p>}
          <button type="button" className="phrase-manage" aria-expanded={managing} onClick={()=>setManaging(current=>!current)}>{managing?'Cerrar administración de mensajes':'Administrar mensajes pregrabados'}</button>
          {managing&&<QuickPhrases kind={kind} value="" onChange={()=>{}} pick manage onCatalogChange={()=>setCatalogRevision(x=>x+1)}/>}
          <div className="case-trace__actions">
            <button type="button" className="case-trace__send" disabled={!canMessage||!text.trim()||busy} onClick={()=>void send()}>
              <Send size={14} aria-hidden="true"/>{busy?'Enviando…':'Enviar al agente'}
            </button>
            {notice&&<span className={`case-trace__notice${notice.ok?'':' is-error'}`} role={notice.ok?'status':'alert'}>{notice.text}</span>}
          </div>
        </div>}
    </RecordSection>:null;

  const title='Historial / Trazabilidad';
  if(events===null)return <RecordSection title={title}><RecordText empty>Cargando trazabilidad…</RecordText></RecordSection>;
  if(!events.length)return <RecordSection title={title}><RecordText empty>{loadError||'Sin cambios de estado registrados.'}</RecordText></RecordSection>;
  return <>
    {loadError&&<p className="case-trace__notice is-error" role="alert">{loadError}</p>}
    <RecordTimeline title={title} items={events.map((ev,i)=>({id:`${ev.at}-${i}`,tone:i===events.length-1?'active':undefined,
      meta:[ev.at?formatDateTime(ev.at):'Sin fecha',ev.actor?`${ev.actor}${ev.actorRole?` (${ev.actorRole})`:''}`:ORIGIN[ev.origin]??ORIGIN.AUTOMATIC].join(' · '),
      title:ev.state,
      /* Motivo de VISINT en palabras (como en Operación), sin el código crudo. */
      detail:[ev.action,ev.reasonCode?visintReasonExplanation(ev.reasonCode,ev.validationType??undefined):ev.detail].filter(Boolean).join(' · ')||undefined}))}/>
  </>;
}
