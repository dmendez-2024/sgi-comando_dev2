import {memo} from 'react';
import {ShieldCheck} from 'lucide-react';
import {PositionDrawResults} from './PositionDrawResults';
import {addDays,formatDate} from '../lib/dates';
import {formatIdScore} from '../lib/rules';

export type DisplaySummary={requiredShifts:number;assignedShifts:number;unassignedShifts:number;coveragePct:number;plannedIcAvg:number;plannedIdAvg:number};

/** Resumen semanal del alcance visible (ID, IC, turnos asignados / sin asignar, cobertura). */
export type DrawRef={planId:string|undefined;planStatus:string|undefined;points:{id:string;name:string}[];refreshKey:number};

function WeeklySummary({weekStart,clientLabel,pointLabel,summary,draw}:{weekStart:string;clientLabel:string;pointLabel:string;summary:DisplaySummary;draw?:DrawRef}){
  return <div className="assignment-summary assignment-summary-top">
    <div><span>Resumen semanal</span><small>{formatDate(weekStart)} – {formatDate(addDays(weekStart,6))} · {clientLabel} · {pointLabel}</small></div>
    <div className="summary-chip"><b>{formatIdScore(summary.plannedIdAvg)}</b><span>ID promedio /100</span></div>
    <div className="summary-chip"><b>{summary.plannedIcAvg||0}%</b><span>IC promedio</span></div>
    <div className="summary-chip"><b>{summary.assignedShifts}</b><span>turnos asignados</span></div>
    <div className="summary-chip warn"><b>{summary.unassignedShifts}</b><span>turnos sin asignar</span></div>
    <div className="summary-chip good"><ShieldCheck size={18}/><b>{summary.coveragePct}%</b><span>de turnos asignados</span></div>
    {draw&&<PositionDrawResults {...draw}/>}
  </div>;
}

export default memo(WeeklySummary);
