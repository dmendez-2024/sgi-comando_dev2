import {X} from 'lucide-react';
import {ROLE_LABEL} from '../constants';
import {formatDateTime} from '../lib/dates';
import {tierMinimum} from '../lib/rules';
import IdTrend from '../components/IdTrend';

/** Detalle de una asignación: persona, evolución del ID, compatibilidad con el Puesto e historial. */
export default function AssignmentInspectorModal({inspector,postTier,onClose}:{inspector:any;postTier?:string|null;onClose:()=>void}){
  const {employee,assignment,compatibility}=inspector;const role=ROLE_LABEL[employee.roleCode]??employee.roleCode;
  return <div className="modal-backdrop assignment-inspector-backdrop" onMouseDown={onClose}><div className="assignment-inspector-modal" onMouseDown={e=>e.stopPropagation()}>
    <button type="button" className="modal-close" aria-label="Cerrar detalle de asignación" onClick={onClose}><X/></button>
    <div className="assignment-inspector-head"><div><span>Detalle de asignación</span><h2>{employee.fullName}</h2><small>{role}</small></div><div className={`assignment-inspector-state ${compatibility.ic>=100&&assignment.idScore>=tierMinimum(postTier)?'good':'warn'}`}><b>CP {compatibility.ic??'—'}%</b><span>ID {assignment.idScore?.toFixed(1)??'—'}</span></div></div>
    <div className="assignment-inspector-grid">
      <section><h3>Resumen de la persona</h3><div className="inspector-person-summary"><div><span>Estado</span><b>{employee.employmentStatus==='ACTIVE'?'Activo':employee.employmentStatus}</b></div><div><span>ID actual</span><b>{employee.idScore?.toFixed(1)??'—'}</b></div><div><span>Turno preferido</span><b>{employee.preferredShift??'—'}</b></div><div><span>Rol</span><b>{role}</b></div></div></section>
      <section><h3>Evolución del ID</h3><small className="uat-reference">Referencia</small><IdTrend score={employee.idScore} className="inspector-id-trend"/></section>
      <section className="inspector-compatibility"><h3>Compatibilidad del Puesto</h3><div className="cp-score"><b>{compatibility.ic??'—'}%</b><span>CP</span></div><div className="cp-skills">{compatibility.skills.map((skill:any)=><div key={skill.code}><span>{skill.label}</span><b className={skill.meets?'meets':'gap'}>{Number(skill.actual).toFixed(1)} / {Number(skill.required).toFixed(1)}</b></div>)}</div></section>
      <section><h3>Historial de esta asignación</h3><div className="assignment-history"><div><b>Asignación inicial</b><span>{assignment.assignedBy??'—'}</span><small>{formatDateTime(assignment.assignedAt)}</small></div>{assignment.reassignedBy&&<div><b>{assignment.status==='POST_PUBLISH_ASSIGNED'?'Asignación posterior':'Reasignación'}</b><span>{assignment.reassignedBy}</span><small>{formatDateTime(assignment.reassignedAt)}</small>{assignment.reassignmentReason&&<em>{assignment.reassignmentReason}</em>}</div>}{!assignment.reassignedBy&&<p>Sin reasignaciones posteriores registradas.</p>}</div></section>
    </div>
  </div></div>;
}
