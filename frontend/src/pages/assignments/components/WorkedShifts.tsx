import {useId,useMemo,useState} from 'react';
import {ChevronDown} from 'lucide-react';
import FeedbackNotice from '../../../ui/FeedbackNotice';
import {StatusBadge} from '../../../ui/StatusBadge';
import {groupWorkedShifts,type WorkedShift,type WorkedShiftGroup} from '../lib/workedShifts';
import './WorkedShifts.css';

/** Puestos donde ha trabajado el agente: un acordeón por Puesto y Turno que se abre para ver cada día con su estado. */
export default function WorkedShifts({shifts}:{shifts:WorkedShift[]}){
  const groups=useMemo(()=>groupWorkedShifts(shifts),[shifts]);
  if(!groups.length)return <FeedbackNotice tone="info" message="Sin asignaciones recientes."/>;
  return <ul className="cj-worked-shifts">{groups.map((group,index)=><Group key={group.key} group={group} defaultOpen={index===0}/>)}</ul>;
}

function Group({group,defaultOpen}:{group:WorkedShiftGroup;defaultOpen:boolean}){
  const [open,setOpen]=useState(defaultOpen);
  const panelId=useId();
  const count=group.days.length;
  return <li className="cj-worked-shifts__group" data-open={open||undefined}>
    <button type="button" className="cj-worked-shifts__toggle" aria-expanded={open} aria-controls={panelId} onClick={()=>setOpen(value=>!value)}>
      <span className="cj-worked-shifts__place">{group.clientName&&<small><span className="sr-only">Cliente: </span>{group.clientName}</small>}<b><span className="sr-only">Punto: </span>{group.pointName}</b></span>
      <span className="cj-worked-shifts__post"><span><b>{group.postCode}</b> · {group.postName}</span><small>{group.shiftName}</small></span>
      <span className="cj-worked-shifts__dates">{group.dates}</span>
      <span className="cj-worked-shifts__count">{count} {count===1?'turno':'turnos'}</span>
      <ChevronDown size={18} className="cj-worked-shifts__chevron" aria-hidden="true"/>
    </button>
    <div id={panelId} className="cj-worked-shifts__panel" hidden={!open}>
      <div className="cj-worked-shifts__heads" aria-hidden="true"><span>Día</span><span>Hora de inicio</span><span>Estado</span></div>
      <ul className="cj-worked-shifts__days">{group.days.map((day,index)=><li key={index}>
        <span className="cj-worked-shifts__day">{day.date}</span><span>{day.hour}</span><StatusBadge label={day.status} tone={day.tone}/>
      </li>)}</ul>
    </div>
  </li>;
}
