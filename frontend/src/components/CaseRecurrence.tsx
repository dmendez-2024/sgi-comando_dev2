import {useEffect,useId,useMemo,useRef,useState} from 'react';
import {Building2,ChevronDown,History,MapPin,ShieldCheck,TriangleAlert,UserRound} from 'lucide-react';
import {api} from '../api';
import DetailAccordion from './DetailAccordion';
import './CaseRecurrence.css';
import './trayTones.css';
import {CategoryIcon, TypeIcon} from './trayIcons';
import {categoryTone,typeTone} from './trayTones';

/** Tipos de Incidente con historial de reincidencias. Hallazgo y Vulnerabilidad aceptan cualquier tipo (es la categoría del reporte). */
export const RECURRENCE_TYPES=['Relevo','Bitácora','Patrulla','Consigna ad hoc','Alarma'];
export type RecurrenceContext={category:string;type:string;client?:string|null;pointId?:string|null;postId?:string|null;at?:string|null;exclude?:string|null;employeeId?:string|null;
  /** Nombres del punto y del puesto del caso, para nombrar el lugar en los textos (el cliente ya viene en client). */
  pointName?:string|null;postName?:string|null};
/** Puesto «código · nombre»: en la lista va solo el código; el nombre completo va en el título (al pasar el mouse). */
const shortPost=(post:string)=>post.includes(' · ')?post.split(' · ')[0]:post;
type PastCase={code:string;at:string|null;client:boolean;point:boolean;post:boolean;agent:boolean;employeeName:string|null;pointName?:string|null;postName?:string|null};
type Recurrence={category:string;type:string;days:number;from:string;to:string;client:number|null;point:number|null;post:number|null;agent:number|null;employeeId:string|null;employeeName:string|null;cases:PastCase[]};
type Scope='client'|'point'|'post'|'agent';
const SCOPES:{key:Scope;label:string;same:string;icon:typeof Building2}[]=[
  {key:'client',label:'Cliente',same:'en este cliente',icon:Building2},
  {key:'point',label:'Punto',same:'en este punto',icon:MapPin},
  {key:'post',label:'Puesto',same:'en este puesto',icon:ShieldCheck},
  {key:'agent',label:'Agente',same:'en cualquier lugar',icon:UserRound}];
const PERIODS=[10,30,60,90];
const DAY=86400000;
/**
 * Vocabulario del cuadro según qué es el caso. Un incumplimiento es una falta del agente; una alarma es el agente en riesgo
 * (no se le culpa); un hallazgo o una vulnerabilidad es algo que el agente reportó del lugar.
 */
type Wording={one:string;many:string;of:string;fem:boolean;verb:string;noVerb:string;title:string;titleHere:string;counts:string};
function wordingFor(category:string,type:string):Wording{
  if(type==='Alarma')return {one:'alarma',many:'alarmas',of:'',fem:true,verb:'Activó',noVerb:'no activó',
    title:'El agente ya activó alarmas antes',titleHere:'Ya hubo alarmas en este lugar',counts:'Solo se cuentan las alarmas que activó este agente'};
  if(category==='Hallazgo'||category==='Vulnerabilidad'){
    const fem=category==='Vulnerabilidad';
    return {one:fem?'vulnerabilidad':'hallazgo',many:fem?'vulnerabilidades':'hallazgos',of:` de ${type}`,fem,verb:'Reportó',noVerb:'no reportó',
      title:'El agente ya reportó esto antes',titleHere:'Ya se reportó esto antes en este lugar',counts:'Solo se cuentan los reportes de este agente'};
  }
  return {one:'incumplimiento',many:'incumplimientos',of:` de ${type}`,fem:false,verb:'Tuvo',noVerb:'no tuvo',
    title:'El agente repite este incumplimiento',titleHere:'Este incumplimiento ya ocurrió antes aquí',counts:'Solo se cuentan los incumplimientos de este agente'};
}
const cap=(w:string)=>w[0].toUpperCase()+w.slice(1);
const startOfDay=(d:Date)=>new Date(d.getFullYear(),d.getMonth(),d.getDate()).getTime();
const shortDate=(d:Date)=>d.toLocaleDateString('es-EC',{day:'numeric',month:'short'}).replace(/\./g,'');
const fullDate=(iso:string)=>{const d=new Date(iso);return `${d.toLocaleDateString('es-EC',{day:'numeric',month:'short',year:'numeric'}).replace(/\./g,'')} · ${d.toLocaleTimeString('es-EC',{hour:'2-digit',minute:'2-digit',hour12:true})}`};
const ago=(iso:string)=>{const n=Math.round((startOfDay(new Date())-startOfDay(new Date(iso)))/DAY);return n<=0?'hoy':n===1?'ayer':`hace ${n} días`};
/** Iniciales del agente: la fichas vienen «Apellido Apellido Nombre Nombre», así que primero el nombre y luego el apellido. */
const initials=(name:string)=>{const w=name.trim().split(/\s+/).filter(Boolean);return (w.length>=3?w[2][0]+w[0][0]:w.map(x=>x[0]).slice(0,2).join('')).toUpperCase()};

/**
 * Reincidencias del caso abierto: eventos previos de la misma categoría y tipo en su Cliente, Punto y Puesto (de
 * cualquier agente, marcando los del mismo) y los del agente del ticket en cualquier lugar.
 * Se consulta sola al abrir el caso; al cambiar de caso se descarta la respuesta anterior. No bloquea la gestión: si falla,
 * lo dice, y no muestra ceros inventados.
 */
export default function CaseRecurrence({context,onOpenCase}:{context:RecurrenceContext;onOpenCase?:(code:string,at:string|null)=>void}){
  const [data,setData]=useState<Recurrence|null>(null);
  const [failed,setFailed]=useState(false);
  const [days,setDays]=useState(30);
  const [picked,setPicked]=useState<Scope|null>(null);
  const [open,setOpen]=useState(false);
  /** Vista del cuadro con agente y lugar: los casos del agente («agent») o los de cualquier agente en el lugar («place»). */
  const [view,setView]=useState<'agent'|'place'>('agent');
  const touched=useRef(false);
  const panelId=useId();
  const {category,type,client,pointId,postId,at,exclude,employeeId,pointName,postName}=context;
  const placeName:Record<Scope,string|null|undefined>={client,point:pointName,post:postName,agent:null};

  useEffect(()=>{
    let current=true;
    setData(null);setFailed(false);setPicked(null);
    api.caseRecurrence({category,type,client:client??'',pointId:pointId??'',postId:postId??'',at:at??'',exclude:exclude??'',employee:employeeId??'',days:String(days),view})
      .then(result=>{if(current)setData(result)})
      .catch(()=>{if(current)setFailed(true)});
    return()=>{current=false};
  },[category,type,client,pointId,postId,at,exclude,employeeId,days,view]);

  // Cada caso abre cerrado; se abre solo si el agente del caso ya tiene antecedentes del mismo tipo (cambia la decisión).
  useEffect(()=>{setOpen(false);setView('agent');touched.current=false},[category,type,exclude,at,employeeId]);
  useEffect(()=>{if(!touched.current&&(data?.agent??0)>0)setOpen(true)},[data]);

  const counts:Record<Scope,number|null|undefined>={client:data?.client,point:data?.point,post:data?.post,agent:data?.agent};
  // Con agente en el caso, todo el cuadro es suyo: Cliente, Punto y Puesto cuentan solo sus casos (lo decide el servidor).
  const hasAgent=!!data?.employeeId;
  const located=!!(client||pointId||postId);
  // Con agente y lugar se elige la vista; en la del lugar los contadores son de cualquier agente (marcando los del mismo).
  const ofAgent=hasAgent&&(!located||view==='agent');
  // Pestañas: los lugares del caso; Agente solo cuando el caso no trae lugar (con lugar, repetiría a Cliente).
  const shown=SCOPES.filter(x=>located?x.key!=='agent':ofAgent?x.key==='agent':x.key!=='agent');
  // Alcance activo: el elegido; si no, el más cercano al caso que tenga antecedentes (Puesto, Punto, Cliente, Agente).
  const closest=(['post','point','client','agent'] as Scope[]).filter(k=>shown.some(x=>x.key===k)).find(k=>(counts[k]??0)>0);
  const active:Scope=picked&&shown.some(x=>x.key===picked)?picked:closest??(shown.some(x=>x.key==='post')?'post':shown[shown.length-1].key);
  const cases=useMemo(()=>(data?.cases??[]).filter(c=>c[active]),[data,active]);
  /** Columna de lugar: en Cliente los casos pueden ser de otros puntos y en Punto de otros puestos; en Puesto todos son del mismo. */
  const place:Scope|null=active==='client'||active==='point'?active:null;
  const repeat=closest?SCOPES.find(x=>x.key===closest)!:null;
  // Casos previos (sin contar el actual), los mismos que dice la pestaña del alcance.
  const previous=closest?(counts[closest] as number):0;
  const words=wordingFor(category,type);
  // «3 incumplimientos de Relevo», «8 alarmas», «2 hallazgos de Iluminación».
  const many=(n:number)=>`${n} ${n===1?words.one:words.many}${words.of}`;
  const previa=(n:number)=>words.fem?(n===1?'previa':'previas'):(n===1?'previo':'previos');
  const thisOne=words.fem?'esta':'este';
  // «en el puesto Guardianía» cuando se conoce el nombre; si no, «en este puesto».
  const where=(k:Scope)=>k==='agent'?SCOPES[3].same:placeName[k]?`${SCOPES.find(x=>x.key===k)!.same.replace('este ','el ')} ${placeName[k]}`:SCOPES.find(x=>x.key===k)!.same;
  /** Igual que where, con el nombre del lugar resaltado para el título de la lista y el aviso de «sin casos». */
  const whereNode=(k:Scope)=>k!=='agent'&&placeName[k]
    ?<>{SCOPES.find(x=>x.key===k)!.same.replace('este ','el ')} <strong className="case-recurrence__place-name">{placeName[k]}</strong></>
    :where(k);

  const timeline=useMemo(()=>{
    if(!data)return null;
    const end=startOfDay(new Date(data.to)),n=data.days;
    const slots:('case'|'now'|null)[]=Array.from({length:n},()=>null);
    const labels:string[]=Array.from({length:n},()=>'');
    const tips:string[]=Array.from({length:n},()=>'');
    let sameDayAsNow=0;
    for(const c of cases){
      if(!c.at)continue;
      const idx=Math.max(0,Math.min(n-1,n-1-Math.round((end-startOfDay(new Date(c.at)))/DAY)));
      // Un caso previo del mismo día que el actual comparte el último punto («Actual»).
      if(idx===n-1){sameDayAsNow=1;continue}
      slots[idx]='case';labels[idx]=String(new Date(c.at).getDate());
      tips[idx]=tips[idx]?`${tips[idx]}, ${c.code}`:`${shortDate(new Date(c.at))}: ${c.code}`;
    }
    const caseDays=slots.filter(s=>s==='case').length+sameDayAsNow;
    slots[n-1]='now';labels[n-1]='Actual';tips[n-1]='Este caso';
    // Una etiqueta que no cabe junto a otra se omite (el punto sigue marcado): números de ~14 px y «Actual» de ~44 px sobre ~400 px de eje.
    const col=400/n,numGap=Math.ceil(14/col),nowGap=Math.ceil(46/col);
    let last=-Infinity;
    for(let i=0;i<n-1;i++){
      if(!labels[i])continue;
      if(i>=n-1-nowGap||i-last<numGap)labels[i]='';else last=i;
    }
    const first=new Date(end-(n-1)*DAY);
    // Varios casos el mismo día comparten un punto: se dice cuántos casos y en cuántos días, para que cuadre con el contador.
    const spread=cases.length>caseDays?`${cases.length} casos en ${caseDays} días · `:'';
    return {slots,labels,tips,range:`${spread}${shortDate(first)} – ${shortDate(new Date(end))}`};
  },[data,cases]);

  const value=(v:number|null|undefined)=>failed?'—':!data?'…':v==null?'—':String(v);
  const caseDates=cases.filter(c=>c.at).map(c=>shortDate(new Date(c.at!))).join(', ');

  const summary=failed?'No se pudieron cargar'
    :!data?'Consultando…'
    :repeat?<span className="detail-acc__alert"><TriangleAlert size={13} aria-hidden="true"/> {previous} {previous===1?words.one:words.many} {previa(previous)} {ofAgent?'del agente ':''}{repeat.same} en {days} días</span>
    :`Sin reincidencias en ${days} días`;

  return <DetailAccordion title="Reincidencias del caso" icon={History} summary={summary} open={open}
    onToggle={next=>{touched.current=true;setOpen(next)}}
    actions={<label className="case-recurrence__period">
      <span className="case-recurrence__sr">Período de consulta</span>
      <select value={days} onChange={event=>setDays(Number(event.target.value))}>
        {PERIODS.map(p=><option key={p} value={p}>Últimos {p} días</option>)}
      </select>
      <ChevronDown size={16} aria-hidden="true"/>
    </label>}>
  <div className="case-recurrence" role="region" aria-label="Reincidencias del caso" aria-busy={!data&&!failed}>

    {failed&&<p className="case-recurrence__error" role="alert">No se pudieron cargar las reincidencias. La gestión del caso no se ve afectada.</p>}

    {repeat&&<div className="case-recurrence__alert" role="status">
      <TriangleAlert size={18} aria-hidden="true"/>
      <div>
        <p>{ofAgent?words.title:words.titleHere}</p>
        <p>{ofAgent?words.verb:'Hubo'} {many(previous)} {where(closest!)} en los últimos {days} días, sin contar {thisOne}.</p>
      </div>
    </div>}

    <div className="case-recurrence__facts">
      <p>Categoría y tipo</p>
      <div className="case-recurrence__pills"><span className={`tray-tone tray-tone--${categoryTone(category)}`}><CategoryIcon category={category}/>{category}</span><span className={`tray-tone tray-tone--${typeTone(category,type)}`}><TypeIcon category={category} type={type}/>{type}</span></div>
      {data?.employeeName&&<>
        <p>Agente</p>
        <div className="case-recurrence__agent"><div className="case-recurrence__avatar" aria-hidden="true">{initials(data.employeeName)}</div>
          <div><p>{data.employeeName}</p><small>{ofAgent?words.counts:'Se cuentan los casos de cualquier agente en el lugar'}</small></div></div>
      </>}
    </div>

    <div className="case-recurrence__block">
      <div className="case-recurrence__row"><p className="case-recurrence__label">Casos previos por lugar</p>
        {hasAgent&&located&&<div className="cj-recurrence-view" role="group" aria-label="Vista de la reincidencia">
          <button type="button" className="cj-recurrence-view__button" aria-pressed={view==='agent'} onClick={()=>{setPicked(null);setView('agent')}}>Este agente</button>
          <button type="button" className="cj-recurrence-view__button" aria-pressed={view==='place'} onClick={()=>{setPicked(null);setView('place')}}>Todo el lugar</button>
        </div>}</div>
      <div className="case-recurrence__tabs" role="tablist" aria-label="Alcance de la reincidencia" style={{gridTemplateColumns:`repeat(${shown.length},minmax(0,1fr))`}}>
        {shown.map(({key,label,icon:Icon})=>
          <button key={key} type="button" role="tab" id={`${panelId}-${key}`} aria-selected={active===key} aria-controls={panelId} onClick={()=>setPicked(key)} title={placeName[key]??undefined}>
            <b>{value(counts[key])}</b>
            <span><Icon size={13} aria-hidden="true"/>{label}</span>
          </button>)}
      </div>
    </div>

    {timeline&&<div className="case-recurrence__block">
      <div className="case-recurrence__row"><p className="case-recurrence__label">Línea de tiempo</p><p className="case-recurrence__muted">{timeline.range}</p></div>
      <div role="img" aria-label={cases.length?`Casos previos ${where(active)}: ${caseDates} y el caso actual`:'Sin casos previos; solo el caso actual'} className="case-recurrence__timeline">
        <div className="case-recurrence__track" aria-hidden="true"><i/>
          <div style={{gridTemplateColumns:`repeat(${timeline.slots.length},minmax(0,1fr))`}}>
            {timeline.slots.map((s,i)=><span key={i} className={s==='case'?'is-case':s==='now'?'is-now':''} title={timeline.tips[i]||undefined}/>)}
          </div>
        </div>
        <div className="case-recurrence__ticks" aria-hidden="true" style={{gridTemplateColumns:`repeat(${timeline.slots.length},minmax(0,1fr))`}}>
          {timeline.labels.map((l,i)=><span key={i} className={timeline.slots[i]==='now'?'is-now':timeline.slots[i]==='case'?'is-case':''}>{l}</span>)}
        </div>
      </div>
      <p className="case-recurrence__legend" aria-hidden="true"><span className="is-case"/>Caso previo (día) <span className="is-now"/>Este caso</p>
    </div>}

    {data&&<div className="case-recurrence__block" id={panelId} role="tabpanel" aria-labelledby={`${panelId}-${active}`}>
      <div className="case-recurrence__row"><h4 className="case-recurrence__sub">{cap(words.many)} {previa(2)}{words.of} {whereNode(active)}</h4><span className="case-recurrence__count">{cases.length}</span></div>
      {cases.length===0
        ?<p className="case-recurrence__empty">{ofAgent?`El agente ${words.noVerb}`:'No hubo'} {words.many}{words.of} {whereNode(active)} en los últimos {days} días.</p>
        :<div className="case-recurrence__scroll" tabIndex={0}><table className="case-recurrence__table">
          <thead><tr><th scope="col">Código</th><th scope="col">Fecha</th>{place&&<th scope="col">{place==='client'?'Lugar':'Puesto'}</th>}{!ofAgent&&<th scope="col">Agente</th>}</tr></thead>
          <tbody>{cases.map((c,i)=><tr key={c.code+i}>
            <th scope="row"><button type="button" className="case-recurrence__code" disabled={!onOpenCase} onClick={()=>onOpenCase?.(c.code,c.at)}>{c.code}</button></th>
            <td>{c.at?<div><span>{fullDate(c.at)}</span><small>{ago(c.at)}</small></div>:'—'}</td>
            {/* Cliente: punto y puesto de cada caso (explica por qué Punto o Puesto pueden quedar en 0); Punto: solo el puesto. */}
            {place==='client'&&<td className="case-recurrence__place"><div><span>{c.pointName||'Sin punto'}</span>{c.postName&&<small title={c.postName}>{shortPost(c.postName)}</small>}</div></td>}
            {place==='point'&&<td className="case-recurrence__place"><span title={c.postName??undefined}>{c.postName?shortPost(c.postName):'Sin puesto'}</span></td>}
            {/* Con agente todos son suyos y del lugar de la pestaña: no hace falta columna de agente ni de lugar. */}
            {!ofAgent&&<td>{c.agent
              ?<span className="case-recurrence__same">Mismo agente</span>
              :<span className="case-recurrence__other" title={c.employeeName??undefined}>{c.employeeName??'Agente sin ficha'}</span>}</td>}
          </tr>)}</tbody>
        </table></div>}
    </div>}
  </div>
  </DetailAccordion>;
}
