import {ArrowRightLeft,CheckCircle2,History,Info,MapPinned,UserCheck,X} from 'lucide-react';
import type {AssignmentReasonContext} from '../types';
import EmployeeAvatar from '../components/EmployeeAvatar';
import './AssignmentReasonDialog.css';

const MAX_REASON=500;

type Props={hasAssignment:boolean;context?:AssignmentReasonContext;reason:string;onReason:(value:string)=>void;onFinish:(reason:string|null)=>void};

/**
 * Motivo obligatorio al asignar o reasignar sobre un plan ya publicado. Muestra a quién se asigna, en qué turno y a quién
 * reemplaza. Enter confirma, Shift+Enter agrega una línea y Escape cancela. Se carga sin lazy: aparece en medio de un arrastre.
 */
export default function AssignmentReasonDialog({hasAssignment,context:c,reason,onReason,onFinish}:Props){
  const title=hasAssignment?'Motivo de la reasignación':'Motivo de la asignación posterior a publicación';
  return <div className="asg-reason-backdrop" onMouseDown={()=>onFinish(null)}>
    <form className="asg-reason-modal" role="dialog" aria-modal="true" aria-labelledby="asg-reason-title" aria-describedby="asg-reason-desc"
      onMouseDown={e=>e.stopPropagation()}
      onSubmit={e=>{e.preventDefault();onFinish(reason)}}
      onKeyDown={e=>{if(e.key==='Escape'){e.preventDefault();onFinish(null)}}}>
      <div className="asg-reason-head">
        <div className={`asg-reason-icon ${hasAssignment?'reassign':''}`}>{hasAssignment?<ArrowRightLeft/>:<History/>}</div>
        <div>
          <small>Asignaciones <b>Plan publicado</b></small>
          <h3 id="asg-reason-title">{title}</h3>
          <p id="asg-reason-desc">{hasAssignment?'Este turno ya tiene a una persona asignada en un plan publicado. Indique por qué se reemplaza.':'El plan de esta semana ya fue publicado. Indique por qué se agrega esta asignación.'}</p>
        </div>
        <button type="button" className="asg-reason-close" aria-label="Cerrar" onClick={()=>onFinish(null)}><X size={18}/></button>
      </div>

      {c&&<div className="asg-reason-context">
        <div><EmployeeAvatar employeeId={c.employeeId} photoKey={c.photoKey}/><span><em>Colaborador</em><strong title={c.employeeName}>{c.employeeName}</strong><small>{c.employeeDetail}</small></span></div>
        <div><i className="asg-reason-post"><MapPinned size={18}/></i><span><em>Turno</em><strong title={c.postTitle}>{c.postTitle}</strong><small title={c.shiftDetail}>{c.shiftDetail}</small></span></div>
        {c.previousEmployeeName&&<div className="asg-reason-replace"><UserCheck size={15}/><span>Reemplaza a <b>{c.previousEmployeeName}</b></span></div>}
      </div>}

      <label className="asg-reason-field">
        <span>Motivo</span>
        <textarea autoFocus aria-label="Motivo" maxLength={MAX_REASON} value={reason} placeholder="Describe el motivo del cambio…"
          onFocus={e=>e.currentTarget.select()} onChange={e=>onReason(e.target.value)}
          onKeyDown={e=>{if(e.key==='Enter'&&!e.shiftKey){e.preventDefault();onFinish(reason)}}}/>
        <footer><span>Enter para confirmar · Shift+Enter para nueva línea</span><span>{reason.length} / {MAX_REASON}</span></footer>
      </label>

      <div className="asg-reason-note"><Info size={15}/><span>El motivo queda registrado en el historial de esta asignación junto con tu usuario y la fecha del cambio.</span></div>

      <div className="asg-reason-actions">
        <button type="button" onClick={()=>onFinish(null)}>Cancelar</button>
        <button type="submit" className="primary"><CheckCircle2 size={15}/>{hasAssignment?'Confirmar reasignación':'Confirmar asignación'}</button>
      </div>
    </form>
  </div>;
}
