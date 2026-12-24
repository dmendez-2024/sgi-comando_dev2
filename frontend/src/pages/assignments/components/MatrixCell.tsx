import {memo} from 'react';
import {Check,Users,X} from 'lucide-react';
import {time} from '../lib/dates';
import {crossesMidnight} from '../lib/shifts';
import {assignmentCardState,assignmentTooltip,compactAssignmentName,formatAssignmentWarning,formatIdOutOf100} from '../lib/rules';
import type {Assignment,Evaluation,Post,Shift} from '../types';
import {toFixedDigits} from '../../../lib/format';

/** Acciones de la celda. Deben tener identidad estable (useStableHandlers) para que el memo funcione. */
export type CellActions={
  hover:(date:string)=>void;
  cellMouseDown:(shift:Shift,e:React.MouseEvent)=>void;
  cellMouseEnter:(shift:Shift)=>void;
  dragOverCell:(shiftId:string)=>void;
  dragLeaveCell:(shiftId:string)=>void;
  dropOnCell:(shift:Shift,evaluation:Evaluation|undefined,e:React.DragEvent)=>void;
  cardClick:(assignment:Assignment)=>void;
  cardDragStart:(assignment:Assignment,e:React.DragEvent)=>void;
  cardDragEnd:()=>void;
  removeAssignment:(assignment:Assignment)=>void;
  startFill:(e:React.MouseEvent)=>void;
};

type Props={
  date:string;past:boolean;copyClass:string;post:Post;shift?:Shift;
  assignment?:Assignment;evaluation?:Evaluation;selected:boolean;bottomRight:boolean;
  editable:boolean;bulkOk:boolean;canEdit:boolean;dragOver:boolean;fillDragging:boolean;fillTarget:boolean;
  actions:CellActions;
  // Marco del ciclo del Puesto (props primitivas para no romper el memo): sombra interior, tinte y tooltip.
  cycleShadow?:string;cycleTint?:string;cycleTitle?:string;
};

/**
 * Una celda día × fila de turno. Con React.memo y props simples, al seleccionar, arrastrar o asignar solo se vuelven a
 * pintar las celdas que cambian (antes se repintaba la matriz completa).
 */
function MatrixCell({date,past,copyClass,post,shift,assignment:a,evaluation:ev,selected,bottomRight,editable,bulkOk,canEdit,dragOver,fillDragging,fillTarget,actions,cycleShadow,cycleTint,cycleTitle}:Props){
  // Capa del marco del ciclo: por encima de la celda (las tarjetas pintarían sobre un borde propio), sin capturar el mouse.
  const cycleStyle=cycleShadow||cycleTint?{position:'relative' as const}:undefined;
  const cycleLayer=cycleStyle?<span aria-hidden="true" style={{position:'absolute',inset:0,pointerEvents:'none',zIndex:2,boxShadow:cycleShadow||undefined,backgroundImage:cycleTint||undefined}}/>:null;
  if(!shift)return <div className={`calendar-day-cell spreadsheet-day-cell ${past?'past-readonly':''} ${copyClass}`} style={cycleStyle} title={cycleTitle} onMouseEnter={()=>actions.hover(date)}><div className="calendar-empty-day">—</div>{cycleLayer}</div>;
  const title=ev?.state==='RED'?ev.blockers.map(x=>x.message).join(' · '):ev?.state==='AMBER'?ev.warnings.map(formatAssignmentWarning).join(' · '):past?'Fecha pasada: solo lectura':undefined;
  const dropState=dragOver&&ev?(ev.state==='GREEN'?'drag-target-green':ev.state==='AMBER'?'drag-target-amber':'drag-target-red'):'';
  const evalClass=ev?.state==='GREEN'?'eligible-green':ev?.state==='AMBER'?'eligible-amber':ev?.state==='RED'?'eligible-red':'';
  return <div className={`calendar-day-cell spreadsheet-day-cell ${past?'past-readonly':''} ${copyClass}`} style={cycleStyle} title={cycleTitle} onMouseEnter={()=>actions.hover(date)}>
    <div data-shift-occurrence={shift.id} className={`spreadsheet-shift-cell ${past?'past-readonly':''} ${dragOver?'drag-over':''} ${dropState} ${a?'filled':''} ${evalClass} ${selected?'cell-selected':''} ${copyClass} ${fillDragging&&fillTarget?'fill-target':''}`} title={title}
      onMouseDown={e=>actions.cellMouseDown(shift,e)}
      onMouseEnter={()=>actions.cellMouseEnter(shift)}
      onDragEnter={e=>{if(!editable||fillDragging)return;e.preventDefault();actions.dragOverCell(shift.id)}}
      onDragOver={e=>{if(!editable||fillDragging)return;e.preventDefault();e.dataTransfer.dropEffect=ev?.state==='RED'?'none':'copy';actions.dragOverCell(shift.id)}}
      onDragLeave={e=>{const next=e.relatedTarget as HTMLElement|null;if(next?.closest?.(`[data-shift-occurrence="${shift.id}"]`))return;actions.dragLeaveCell(shift.id)}}
      onDrop={e=>{if(!editable||fillDragging)return;e.preventDefault();actions.dropOnCell(shift,ev,e)}}>
      <div className="whole-shift-time"><span title={`${time(shift.startsAt)} – ${time(shift.endsAt)}${crossesMidnight(shift)?' (día siguiente)':''}`}>{time(shift.startsAt)} – {time(shift.endsAt)}</span>{crossesMidnight(shift)&&<b>+1</b>}</div>
      {a?<div className={`assignment-card-v05 spreadsheet-card assignment-card-compact ${assignmentCardState(a,post)} ${bulkOk?'has-remove':''}`} draggable={editable}
          onMouseDown={e=>e.stopPropagation()}
          onClick={e=>{e.stopPropagation();actions.cardClick(a)}}
          onDragStart={e=>{if(!editable){e.preventDefault();return}actions.cardDragStart(a,e)}}
          onDragEnd={actions.cardDragEnd}>
        <span className="assignment-status-dot" aria-hidden="true"/>
        <div className="assignment-compact-copy" title={assignmentTooltip(a)}><strong>{compactAssignmentName(a.employeeName)}</strong><span>ID {formatIdOutOf100(a.idScore)} · CP {a.ic!=null?`${toFixedDigits(a.ic,0)}%`:'—'}</span></div>
        {a.reliefDone&&<span className="assignment-assigned-check" role="img" title="Relevo realizado" aria-label="Relevo realizado"><Check size={16} strokeWidth={3} aria-hidden="true"/></span>}
        {bulkOk&&<button type="button" className="remove-assignment" onClick={e=>{e.stopPropagation();actions.removeAssignment(a)}}><X size={12}/></button>}
      </div>:<div className="empty-slot spreadsheet-empty"><Users size={14}/><span>{ev?.state==='GREEN'?'Asignable':ev?.state==='AMBER'?'Revisar IC / ID':ev?.state==='RED'?'No asignable':past?'Histórico':canEdit?'Asignar':'Solo lectura'}</span></div>}
      {bottomRight&&bulkOk&&<button type="button" className="fill-handle" title="Arrastrar para rellenar / repetir patrón" onMouseDown={actions.startFill}/>}
    </div>
    {cycleLayer}
  </div>;
}

export default memo(MatrixCell);
