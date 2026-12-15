import {useCallback,useEffect,useRef,useState} from 'react';
import {Bot,ListChecks,MessageSquareText,Send,Smartphone,UserRound} from 'lucide-react';
import {api,type CaseEvent,type UatUser} from '../api';
import {errorMessage} from '../lib/errors';
import {formatDateTime} from '../lib/format';
import {visintReasonExplanation} from '../pages/visintReasonCodes';
import DetailAccordion from './DetailAccordion';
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

const ORIGIN:Record<CaseEvent['origin'],{label:string;icon:typeof Bot}>={
  AUTOMATIC:{label:'Automático',icon:Bot},AGENT:{label:'Agente (app)',icon:Smartphone},MANUAL:{label:'Manual',icon:UserRound}
};

/**
 * COM-03 en el detalle de un caso de consigna:
 * <ul><li>Mensaje al agente: uno de los cuatro pregrabados de su tipo, enviado por Comunicación.</li>
 * <li>Trazabilidad: cada cambio de estado con fecha y hora, usuario y acción (si aplica), y si fue automático, del agente o manual.</li></ul>
 * baseEvents: pasos que la fila ya conoce y el servidor no reconstruye (la ejecución de una consigna sin excepción).
 */
export default function CaseTraceability({caseId,trayType,employeeId,companyId,agentName,user,baseEvents=[],revision=0}:{
  caseId:string;trayType:string;employeeId?:string|null;companyId?:string|null;agentName?:string;user:UatUser;baseEvents?:CaseEvent[];
  /** Sube cuando el monitorista decide o genera el incidente con el detalle abierto: la trazabilidad se vuelve a pedir. */
  revision?:number;
}){
  const kind=agentMessageKind(trayType);
  const [events,setEvents]=useState<CaseEvent[]|null>(null);
  const [loadError,setLoadError]=useState('');
  const [text,setText]=useState('');
  const [busy,setBusy]=useState(false);
  const [notice,setNotice]=useState<{ok:boolean;text:string}|null>(null);
  const requestId=useRef(crypto.randomUUID());
  const canMessage=CAN_MESSAGE.has(user)&&!!employeeId&&!!companyId;
  const base=JSON.stringify(baseEvents);

  const load=useCallback(async()=>{
    setLoadError('');
    try{
      const server=await api.caseTimeline(caseId);
      const all=[...(JSON.parse(base) as CaseEvent[]),...server];
      all.sort((a,b)=>(a.at??'9999').localeCompare(b.at??'9999'));
      setEvents(all);
    }catch(e){setEvents(JSON.parse(base));setLoadError(errorMessage(e,{fallback:'No se pudo cargar la trazabilidad del caso.'}))}
  },[caseId,base]);

  useEffect(()=>{setEvents(null);setText('');setNotice(null);requestId.current=crypto.randomUUID();void load()},[load]);
  // Decisión o incidente con el panel abierto: recarga sin borrar el mensaje que se está eligiendo.
  const firstRevision=useRef(revision);
  useEffect(()=>{if(revision!==firstRevision.current)void load()},[revision,load]);

  async function send(){
    if(!canMessage||!text.trim()||busy)return;
    setBusy(true);setNotice(null);
    try{
      await api.sendCaseMessage(caseId,{clientRequestId:requestId.current,employeeId:employeeId!,companyId:companyId!,phraseKind:kind,text:text.trim()});
      requestId.current=crypto.randomUUID();
      setNotice({ok:true,text:`Mensaje enviado a ${agentName||'el agente'} por Comunicación.`});setText('');
      await load();
    }catch(e){setNotice({ok:false,text:errorMessage(e,{fallback:'No se pudo enviar el mensaje al agente.',conflict:'Este mensaje ya se envió al agente hace pocos minutos.'})})}
    finally{setBusy(false)}
  }

  const sent=(events??[]).filter(ev=>ev.state==='Mensaje al agente');
  const lastSent=sent.at(-1);
  const last=events?.at(-1);
  const messageSummary=!employeeId?'Sin agente identificado'
    :events===null?'Cargando…'
    :lastSent?`${sent.length===1?'1 mensaje enviado':`${sent.length} mensajes enviados`} · último ${lastSent.at?formatDateTime(lastSent.at):'sin fecha'}`
    :'Ningún mensaje enviado';
  const traceSummary=events===null?'Cargando…'
    :!last?'Sin cambios de estado registrados'
    :`${events.length===1?'1 evento':`${events.length} eventos`} · último: ${last.state}${last.at?`, ${formatDateTime(last.at)}`:''}`;

  return <>
    {CAN_MESSAGE.has(user)&&<DetailAccordion key={`msg-${caseId}`} title="Mensaje al agente" icon={MessageSquareText} summary={messageSummary}>
      {!employeeId
        ?<p className="case-trace__empty">El caso no tiene un agente identificado al que escribir.</p>
        :<div className="case-trace__message">
          <p className="case-trace__hint">Elija uno de los mensajes pregrabados para {agentName||'el agente'}. Se envía por Comunicación y queda en la trazabilidad del caso.</p>
          <QuickPhrases kind={kind} value={text} onChange={value=>{setText(value);setNotice(null)}} pick disabled={busy}/>
          <div className="case-trace__actions">
            <button type="button" className="case-trace__send" disabled={!canMessage||!text.trim()||busy} onClick={()=>void send()}>
              <Send size={14} aria-hidden="true"/>{busy?'Enviando…':'Enviar al agente'}
            </button>
            {notice&&<span className={`case-trace__notice${notice.ok?'':' is-error'}`} role={notice.ok?'status':'alert'}>{notice.text}</span>}
          </div>
        </div>}
    </DetailAccordion>}
    <DetailAccordion key={`trace-${caseId}`} title="Trazabilidad del caso" icon={ListChecks} summary={traceSummary}>
      {loadError&&<p className="case-trace__notice is-error" role="alert">{loadError}</p>}
      {events===null
        ?<p className="case-trace__empty" role="status">Cargando trazabilidad…</p>
        :events.length===0
        ?<p className="case-trace__empty">Sin cambios de estado registrados.</p>
        :<ol className="case-trace__list">
          {events.map((ev,i)=>{const origin=ORIGIN[ev.origin]??ORIGIN.AUTOMATIC;const Icon=ev.state==='Mensaje al agente'?MessageSquareText:origin.icon;
            return <li key={`${ev.at}-${i}`} className={`case-trace__item is-${ev.origin.toLowerCase()}`}>
              <span className="case-trace__dot" aria-hidden="true"><Icon size={13}/></span>
              <div className="case-trace__body">
                <div className="case-trace__head"><strong>{ev.state}</strong><time>{ev.at?formatDateTime(ev.at):'Sin fecha'}</time></div>
                <div className="case-trace__meta">
                  <span className="case-trace__origin">{origin.label}</span>
                  {ev.actor&&<span>{ev.actor}{ev.actorRole?` · ${ev.actorRole}`:''}</span>}
                </div>
                {ev.action&&<p className="case-trace__action">{ev.action}</p>}
                {ev.reasonCode
                  /* Motivo de VISINT en palabras (como en Operación); el código queda al final para soporte. */
                  ?<p className="case-trace__detail">{visintReasonExplanation(ev.reasonCode,ev.validationType??undefined)}<span className="case-trace__code"> Código: {ev.reasonCode}</span></p>
                  :ev.detail&&<p className="case-trace__detail">{ev.detail}</p>}
              </div>
            </li>})}
        </ol>}
    </DetailAccordion>
  </>;
}
