import {Building2,CircleAlert,ShieldCheck,SquareCheck,UserRound,type LucideIcon} from 'lucide-react';
import {StatusBadge} from '../ui/StatusBadge';
import type {CaseStates as States,StateChip,StateTone} from '../pages/trayStates';
import DetailAccordion from './DetailAccordion';
import './CaseStates.css';

/** Frase corta bajo cada estado: responde la pregunta de la pizarra (¿qué hizo el agente?, ¿es válida la evidencia?, ¿cuál es la resolución?). */
const EXECUTION_HINT:Record<string,string>={
  'Pendiente':'Aún no inicia','En curso':'En ejecución','Efectuado':'Etapa completada','Efectuado (con obs)':'Completada con observación',
  'Tardío':'Completada fuera de tiempo','Efectuado parcialmente':'Completada en parte','Efectuado parcialmente (con obs)':'Completada en parte, con observación',
  'No efectuado':'No se ejecutó',
};
const VISINT_HINT:Record<string,string>={'Pendiente':'En revisión','Aprobado':'Evidencia válida','Rechazado':'No superó la revisión'};
const MONITORING_HINT:Record<string,string>={
  'Pendiente':'Por resolver','Aprobado':'Sin observaciones','Rechazado sin sanción':'Sin medida disciplinaria','Rechazado con sanción':'Con medida disciplinaria',
};

type Row={key:string;icon:LucideIcon;label:string;chip:StateChip|null;hint:Record<string,string>;empty:string};

/** Estados de una consigna en el detalle de la Consola: Ejecución, Validación VISINT y Resolución Comando, en acordeón. */
export default function CaseStates({states,defaultOpen=false}:{states:States;defaultOpen?:boolean}){
  const rows:Row[]=[
    {key:'execution',icon:UserRound,label:'Ejecución',chip:states.management,hint:EXECUTION_HINT,empty:''},
    {key:'visint',icon:ShieldCheck,label:'Validación VISINT',chip:states.visint,hint:VISINT_HINT,empty:'Sin evidencia que revisar'},
    {key:'monitoring',icon:Building2,label:'Resolución Comando',chip:states.monitoring,hint:MONITORING_HINT,empty:'Sin resolución que registrar'},
  ];
  const notes=rows.map(r=>r.chip?.note).filter((n):n is string=>!!n);
  // Cerrado muestra el último estado que ya tiene valor: la resolución si existe, si no VISINT, si no la ejecución.
  const latest=[...rows].reverse().find(r=>r.chip)?.chip??null;

  return <DetailAccordion title="Estados del caso" icon={SquareCheck} defaultOpen={defaultOpen} className="case-states"
    summary={latest&&<StatusBadge label={latest.label} tone={latest.tone}/>}>
    <ul className="case-states__list">
      {rows.map(r=>{
        const Icon=r.icon;const tone:StateTone=r.chip?.tone??'neutral';
        return <li key={r.key} className="case-states__row">
          <span className={`case-states__icon is-${tone}`} aria-hidden="true"><Icon size={18}/></span>
          <span className="case-states__text">
            <strong>{r.label}</strong>
            <small>{r.chip?(r.hint[r.chip.label]??''):r.empty}</small>
          </span>
          {r.chip?<StatusBadge label={r.chip.label} tone={r.chip.tone}/>:<span className="case-states__na">No aplica</span>}
        </li>;
      })}
    </ul>
    {notes.map(n=><p key={n} className="case-states__note"><span className="case-states__note-icon" aria-hidden="true"><CircleAlert size={14}/></span>{n}</p>)}
  </DetailAccordion>;
}
