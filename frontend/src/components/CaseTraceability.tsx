import {useCallback,useEffect,useRef,useState,type ReactNode} from 'react';
import {History,MessageSquareText,Send} from 'lucide-react';
import {api,type CaseEvent,type UatUser} from '../api';
import {errorMessage} from '../lib/errors';
import {formatDateTime,formatTime} from '../lib/format';
import {visintReasonExplanation} from '../pages/visintReasonCodes';
import {reportRoleLabel,reportStates} from '../pages/trayStates';
import {RecordSection,RecordText,RecordTimeline} from '../ui/RecordView';
import {RecordCard,RecordCardTimeline} from '../ui/RecordCard';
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
/** Estado de la novedad al que lleva cada acción, si el historial no lo informa. */
const REPORT_ACTION_STATUS:Record<string,string>={CONFIRM:'CONFIRMED',APPROVE:'APPROVED',FINALIZE:'FINALIZED',DISCARD:'DISCARDED'};

/**
 * Pasos seguidos del sistema con el mismo estado (p. ej. dos «Tardío» o tres «Sin atender») van en una sola entrada:
 * el estado una vez y, dentro, cada paso con su hora. Los pasos de personas o del agente no se juntan: cada uno es una acción.
 */
/**
 * Pasos del Estado de resolución (Cumplimiento Monitoreo), con las mismas etiquetas que la columna de la Consola. Se derivan
 * de los hechos del historial: el caso llega a Comando (Pendiente), el monitorista decide, se emite el incidente o cambia la
 * sanción. Solo se agrega un paso cuando la resolución cambia; cada uno va justo después del hecho que lo causó.
 */
const DEAD_SANCTION=/^Sanción (anulada|rechazada)$/;
export function withResolutionSteps(events:CaseEvent[]):CaseEvent[]{
  // En un turno con faltas de más de un agente, cada falta (ev.fault) se resuelve aparte y el paso dice de quién es.
  const resolved=new Map<string,string>();const out:CaseEvent[]=[];
  for(const ev of events){
    out.push(ev);
    const fault=ev.fault??'',current=resolved.get(fault)??'';
    const detail=ev.detail??'';
    const next=ev.state==='Comando: Aprobado'?'Aprobado'
      :ev.state==='Comando: Rechazado'||ev.state==='Incidente emitido'?(current==='Rechazado con sanción'?current:'Rechazado sin sanción')
      :ev.state.startsWith('Sanción ')?(DEAD_SANCTION.test(ev.state)?'Rechazado sin sanción':'Rechazado con sanción')
      :ev.state==='VISINT: Aprobado'&&!current?'Aprobado'
      :!current&&(ev.state==='VISINT: Rechazado'||/Pasó a Incumplimientos/.test(detail)||(ev.origin==='AUTOMATIC'&&ev.state==='No efectuado'))?'Pendiente'
      :'';
    if(!next||next===current)continue;
    resolved.set(fault,next);
    const why=next==='Pendiente'?'El caso llegó a Comando y espera su decisión.'
      :ev.state==='VISINT: Aprobado'?'VISINT aprobó la evidencia: no queda una decisión por tomar.'
      :ev.state==='Comando: Rechazado'?'El monitorista marcó «no cumple»; falta emitir el incidente.'
      :ev.state==='Comando: Aprobado'?'El monitorista marcó «sí cumple».'
      :ev.state==='Incidente emitido'?'Se emitió el incidente sin sanción vigente.'
      :`${ev.state}.`;
    // El agente reporta la consigna no cumplida, pero quien la lleva a Comando es el sistema.
    const system=ev.origin==='AUTOMATIC'&&ev.state==='No efectuado'?{actor:'SGI',actorRole:null}:{};
    out.push({...ev,...system,state:`Estado de resolución: ${next}`,action:null,detail:fault?`Falta de ${fault}: ${why.charAt(0).toLowerCase()}${why.slice(1)}`:why,reasonCode:null,validationType:null});
  }
  return out;
}

/**
 * Pasos del Estado de ejecución (los tramos del sistema, el cambio de agente y lo que hizo el Agente). Consignas solo muestra estos: la resolución
 * (decisión del monitorista, incidente, sanción) y los mensajes al Agente son la gestión de la Consola.
 */
const EXECUTION_STEPS:ReadonlySet<string>=new Set(['Pendiente','Tardío','Cambio de agente','En curso','Efectuado','Efectuado (con obs)',
  'Efectuado parcialmente','Efectuado parcialmente (con obs)','No efectuado']);

function groupSteps(events:CaseEvent[]):CaseEvent[][]{
  const groups:CaseEvent[][]=[];
  for(const ev of events){
    const last=groups.at(-1)?.[0];
    if(last&&ev.origin==='AUTOMATIC'&&last.origin==='AUTOMATIC'&&last.state===ev.state&&(last.actor??'')===(ev.actor??'')&&(last.fault??'')===(ev.fault??''))groups.at(-1)!.push(ev);
    else groups.push([ev]);
  }
  return groups;
}
/** Dentro de un mismo grupo, cada paso dice solo lo nuevo: las partes («a · b») ya dichas en un paso anterior no se repiten. */
function fresh(details:string[]):string[]{
  const said=new Set<string>();
  return details.map(text=>{
    const parts=text.split(' · ');
    const left=parts.filter(part=>!said.has(part));
    parts.forEach(part=>said.add(part));
    return (left.length?left:parts.slice(0,1)).join(' · ');
  });
}
const dayTimeFormat=new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',hour:'2-digit',minute:'2-digit'});
/** «16/12, 08:00 p. m.»: el paso de otro día dentro de un grupo; la hora no se parte entre líneas. */
const dayTime=(value:string)=>dayTimeFormat.format(new Date(value)).replace(/(\d{1,2}:\d{2})\s(.*)$/,(_,h:string,m:string)=>`${h}\u00a0${m.replace(/\s/g,'\u00a0')}`);
const sameDay=(a:string,b:string)=>new Date(a).toDateString()===new Date(b).toDateString();

export default function CaseTraceability({part,onSent,history='case',executionOnly=false,fallback,reportId,caseId,trayType,employeeId,companyId,agentName,user,baseEvents=[],revision=0,cards=false}:{
  /** message: el acordeón «Mensaje al agente»; trace: la trazabilidad, que cierra el detalle del caso. */
  part:'message'|'trace';
  /**
   * De dónde sale la trazabilidad: case = la arma el servidor (consignas: VISINT, incumplimientos y mensajes);
   * report = historial de la novedad del Operador (reportId), como en Novedades; local = solo los pasos que la fila conoce (baseEvents).
   */
  history?:'case'|'report'|'local';reportId?:string;
  /** Solo los pasos del Estado de ejecución (Consignas), sin la resolución del monitorista ni los mensajes al Agente. */
  executionOnly?:boolean;
  /** Lo que se muestra si el historial del caso no carga o no tiene pasos (Consignas: los hitos propios de la ejecución). */
  fallback?:ReactNode;
  /** Mensaje enviado: quien muestra la trazabilidad la vuelve a pedir. */
  onSent?:()=>void;
  caseId:string;trayType:string;employeeId?:string|null;companyId?:string|null;agentName?:string;user:UatUser;baseEvents?:CaseEvent[];
  /** Sube cuando el monitorista decide o genera el incidente con el detalle abierto: la trazabilidad se vuelve a pedir. */
  revision?:number;
  /** Secciones en tarjetas, como el detalle de Consignas (Consola). */
  cards?:boolean;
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
        // Novedad: el Estado de ejecución al que llevó cada paso (como la columna) y debajo la acción con su comentario.
        :history==='report'?(await api.operationalReportHistory(reportId??'')).map(event=>({at:event.createdAt?String(event.createdAt):null,
          state:reportStates(String(event.resultingStatus??REPORT_ACTION_STATUS[String(event.action)]??'PENDING')).management,
          actor:event.actor?String(event.actor):null,actorRole:reportRoleLabel(event.actorRole?String(event.actorRole):null)||null,
          action:REPORT_ACTION[String(event.action)]??'Novedad actualizada',detail:event.comment?String(event.comment):null,origin:'MANUAL' as const}))
        :await api.caseTimeline(caseId);
      const all=[...(JSON.parse(base) as CaseEvent[]),...server].filter(ev=>!executionOnly||EXECUTION_STEPS.has(ev.state));
      all.sort((a,b)=>(a.at??'9999').localeCompare(b.at??'9999'));
      setEvents(history==='case'&&!executionOnly?withResolutionSteps(all):all);
    }catch(e){setEvents(JSON.parse(base));setLoadError(errorMessage(e,{fallback:'No se pudo cargar la trazabilidad del caso.'}))}
  },[caseId,base,history,reportId,executionOnly]);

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
  const section=(heading:string,icon:typeof History,children:ReactNode)=>cards?<RecordCard icon={icon} title={heading}>{children}</RecordCard>:<RecordSection title={heading}>{children}</RecordSection>;
  if(part==='message')return CAN_MESSAGE.has(user)?section('Mensaje al agente por la app SGI Operador',MessageSquareText,<>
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
    </>):null;

  const title='Historial / Trazabilidad';
  if(events===null)return section(title,History,<RecordText empty>Cargando trazabilidad…</RecordText>);
  if(fallback!==undefined&&(loadError||!events.length))return <>{fallback}</>;
  if(!events.length)return section(title,History,<RecordText empty>{loadError||'Sin cambios de estado registrados.'}</RecordText>);
  const who=(ev:CaseEvent)=>ev.actor?`${ev.actor}${ev.actorRole?` (${ev.actorRole})`:''}`:ORIGIN[ev.origin]??ORIGIN.AUTOMATIC;
  /* Motivo de VISINT en palabras (como en Operación), sin el código crudo. */
  const detailOf=(ev:CaseEvent)=>[ev.action,ev.reasonCode?visintReasonExplanation(ev.reasonCode,ev.validationType??undefined):ev.detail].filter(Boolean).join(' · ');
  const groups=groupSteps(events);
  const items=groups.map((group,i)=>{
    const first=group[0],last=group.at(-1)!;
    const tone=i===groups.length-1?'active':undefined;
    if(group.length===1)return {id:`${first.at}-${i}`,tone,meta:[first.at?formatDateTime(first.at):'Sin fecha',who(first)].join(' · '),title:first.state,detail:detailOf(first)||undefined};
    // Varios pasos del mismo estado: «15/12/2026, 07:50 p. m. – 08:00 p. m.» y, en un recuadro, cada paso con su hora.
    const end=first.at&&last.at?(sameDay(first.at,last.at)?formatTime(last.at):formatDateTime(last.at)):null;
    const steps=fresh(group.map(ev=>detailOf(ev)||ev.state));
    return {id:`${first.at}-${i}`,tone,
      meta:[first.at?`${formatDateTime(first.at)}${end?` – ${end}`:''}`:'Sin fecha',who(first)].join(' · '),
      title:first.state,
      detail:<span className="case-trace__steps">{group.map((ev,j)=><span key={j} className="case-trace__step">
        <time dateTime={ev.at??undefined}>{!ev.at?'Sin fecha':first.at&&sameDay(first.at,ev.at)?formatTime(ev.at):dayTime(ev.at)}</time>
        <span>{steps[j]}</span></span>)}</span>};
  });
  return <>
    {loadError&&<p className="case-trace__notice is-error" role="alert">{loadError}</p>}
    {cards?<RecordCardTimeline icon={History} title={title} items={items}/>:<RecordTimeline title={title} items={items}/>}
  </>;
}
