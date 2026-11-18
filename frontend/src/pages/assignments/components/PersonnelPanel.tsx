import {memo} from 'react';
import {ChevronDown,Search} from 'lucide-react';
import {PERSONNEL_SORT_COLUMNS,ROLE_LABEL,WEEKLY_REFERENCE_HOURS} from '../constants';
import {icClass} from '../lib/rules';
import {unavailabilityDays,unavailabilityLabel} from '../lib/shifts';
import type {Personnel,PersonnelRole,PersonnelSort,SortDirection} from '../types';
import EmployeeAvatar from './EmployeeAvatar';

export type PersonnelActions={
  rowClick:(person:Personnel)=>void;
  rowDragStart:(person:Personnel,e:React.DragEvent)=>void;
  openEmployee:(employeeId:string)=>void;
};

const PersonnelRow=memo(function PersonnelRow({p,selected,canEdit,actions}:{p:Personnel;selected:boolean;canEdit:boolean;actions:PersonnelActions}){
  const un=p.unavailability[0],free=Math.max(0,WEEKLY_REFERENCE_HOURS-p.assignedHours);const transferable=!p.transfer&&canEdit&&p.employmentStatus==='ACTIVE';
  return <div className={`personnel-table-row ${un?'unavailable':''} ${p.transfer?'transfer-pending':''} ${selected?'selected':''}`} draggable={transferable}
    onClick={()=>actions.rowClick(p)}
    onDragStart={e=>{if(!transferable){e.preventDefault();return}actions.rowDragStart(p,e)}}>
    <div className="person-cell"><EmployeeAvatar employeeId={p.employeeId} photoKey={p.photoKey} lazy/><div><button className="person-name-link" onClick={e=>{e.stopPropagation();actions.openEmployee(p.employeeId)}}>{p.fullName}</button><small className="person-identification">Cédula: {p.identificationNumber?.trim()||'—'}</small><span>{ROLE_LABEL[p.roleCode]??p.roleCode}</span>{un&&<small>{unavailabilityLabel(un)} · {unavailabilityDays(un)} d</small>}{p.transfer&&<small className={`transfer-badge ${p.transfer.direction==='INCOMING'?'incoming':'outgoing'}`}>{p.transfer.direction==='INCOMING'?'Entrante':'Saliente'}</small>}</div></div>
    <b className={`compact-id ${icClass(p.idScore==null?undefined:p.idScore*10)}`}>{p.idScore?.toFixed(1)??'—'}</b><strong>{free} h</strong>
  </div>;
});

type Props={
  weekLabel:string;collapsed:boolean;onToggleCollapsed:()=>void;
  query:string;onQuery:(value:string)=>void;role:string;onRole:(value:string)=>void;roles:PersonnelRole[];
  availability:string;onAvailability:(value:string)=>void;sort:{key:PersonnelSort;direction:SortDirection};onSort:(key:PersonnelSort)=>void;
  personnel:Personnel[];loading:boolean;selectedEmployeeId:string;canEdit:boolean;
  listRef:React.RefObject<HTMLDivElement|null>;onScroll:(e:React.UIEvent<HTMLDivElement>)=>void;actions:PersonnelActions;
};

/** Panel "Personal disponible". Memo: no se repinta al seleccionar celdas o mover el mouse sobre la matriz. */
function PersonnelPanel(p:Props){
  return <aside className={`personnel-pool spreadsheet-personnel ${p.collapsed?'collapsed':''}`}>
    <div className="pool-title"><div><h3>Personal disponible</h3><small>{p.weekLabel}</small></div><button className="pool-collapse pool-collapse-button" onClick={p.onToggleCollapsed} title={p.collapsed?'Expandir personal':'Colapsar personal'}><ChevronDown size={16}/></button></div>
    {!p.collapsed&&<>
      <div className="pool-search"><Search size={15}/><input placeholder="Buscar por nombre o cédula…" value={p.query} onChange={e=>p.onQuery(e.target.value)}/></div>
      <div className="pool-filters">
        <select value={p.role} onChange={e=>p.onRole(e.target.value)}><option value="">Todos los roles asignables</option>{p.roles.map(item=><option key={item.code} value={item.code}>{item.label}</option>)}</select>
        <select value={p.availability} onChange={e=>p.onAvailability(e.target.value)}><option value="">Todos</option><option value="AVAILABLE">Disponibles</option><option value="MEDICAL_LEAVE">Permiso médico</option><option value="PERMISSION">Permisos generales</option><option value="VACATION">Vacaciones</option><option value="REQUIRED_CHANGE">Cambio requerido</option><option value="OUTGOING">Transferencias salientes</option><option value="INCOMING">Transferencias entrantes</option></select>
      </div>
      <div className="personnel-table-head">{PERSONNEL_SORT_COLUMNS.map(({key,label})=><button key={key} type="button" className={p.sort.key===key?'active':''} onClick={()=>p.onSort(key)} aria-pressed={p.sort.key===key} aria-label={`Ordenar por ${label}; ${p.sort.key===key&&p.sort.direction==='ASC'?'descendente':'ascendente'}`}><span>{label}</span><span className="personnel-sort-indicator" aria-hidden="true">{p.sort.key===key?(p.sort.direction==='ASC'?'↑':'↓'):'↕'}</span></button>)}</div>
      <div className="personnel-list personnel-table-body" ref={p.listRef} onScroll={p.onScroll}>
        {p.personnel.map(person=><PersonnelRow key={person.employeeId} p={person} selected={p.selectedEmployeeId===person.employeeId} canEdit={p.canEdit} actions={p.actions}/>)}
        {!p.loading&&!p.personnel.length&&<div className="pool-empty">No hay personal para estos filtros.</div>}
      </div>
      <div className="pool-foot">SIC: RRHH LOCAL · read-only</div>
    </>}
  </aside>;
}

export default memo(PersonnelPanel);
