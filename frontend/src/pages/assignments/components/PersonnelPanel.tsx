import SearchableSelect from '../../../ui/SearchableSelect';
import {memo} from 'react';
import {ArrowDown,ArrowUp,ArrowUpDown,ChevronLeft,Search} from 'lucide-react';
import {TextInput} from '../../../ui/Field';
import {PERSONNEL_SORT_COLUMNS,ROLE_LABEL,WEEKLY_REFERENCE_HOURS} from '../constants';
import {icClass} from '../lib/rules';
import {unavailabilityDays,unavailabilityLabel} from '../lib/shifts';
import type {Personnel,PersonnelRole,PersonnelSort,SortDirection} from '../types';
import EmployeeAvatar from './EmployeeAvatar';
import {toFixedDigits} from '../../../lib/format';

export type PersonnelActions={
  rowClick:(person:Personnel)=>void;
  rowDragStart:(person:Personnel,e:React.DragEvent)=>void;
  rowDragEnd:()=>void;
  openEmployee:(employeeId:string)=>void;
};

const PersonnelRow=memo(function PersonnelRow({p,selected,canEdit,actions}:{p:Personnel;selected:boolean;canEdit:boolean;actions:PersonnelActions}){
  const un=p.unavailability[0],free=Math.max(0,WEEKLY_REFERENCE_HOURS-p.assignedHours);const transferable=!p.transfer&&canEdit&&p.employmentStatus==='ACTIVE';
  return <div className={`personnel-table-row ${un?'unavailable':''} ${p.transfer?'transfer-pending':''} ${selected?'selected':''}`} draggable={transferable}
    onClick={()=>actions.rowClick(p)}
    onDragStart={e=>{if(!transferable){e.preventDefault();return}actions.rowDragStart(p,e)}} onDragEnd={actions.rowDragEnd}>
    <div className="person-cell"><EmployeeAvatar employeeId={p.employeeId} photoKey={p.photoKey} lazy/><div><button type="button" className="person-name-link" onClick={e=>{e.stopPropagation();actions.openEmployee(p.employeeId)}}>{p.fullName}</button><small className="person-identification">Cédula: {p.identificationNumber?.trim()||'—'}</small><span>{ROLE_LABEL[p.roleCode]??p.roleCode}</span>{un&&<small>{unavailabilityLabel(un)} · {unavailabilityDays(un)} d</small>}{p.transfer&&<small className={`transfer-badge ${p.transfer.direction==='INCOMING'?'incoming':'outgoing'}`}>{p.transfer.direction==='INCOMING'?'Entrante':'Saliente'}</small>}</div></div>
    <b className={`compact-id ${icClass(p.idScore==null?undefined:p.idScore*10)}`}>{(p.idScore==null?undefined:toFixedDigits(p.idScore,2))??'—'}</b><strong>{free} h</strong>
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
    <div className="pool-title"><div><h3>Personal disponible</h3><small>{p.weekLabel}</small></div>{/* El chevron apunta hacia donde se mueve el panel: ← / → en escritorio (se contrae a una columna), ↑ / ↓ cuando está apilado (Assignments.css). */}<button type="button" className="pool-collapse pool-collapse-button" onClick={p.onToggleCollapsed} aria-expanded={!p.collapsed} aria-label={p.collapsed?'Expandir personal disponible':'Contraer personal disponible'} title={p.collapsed?'Expandir personal':'Contraer personal'}><ChevronLeft size={16} aria-hidden="true"/></button></div>
    {!p.collapsed&&<>
      <TextInput className="pool-search-field" label="Buscar personal" hideLabel startIcon={Search} placeholder="Buscar por nombre o cédula…" value={p.query} onChange={e=>p.onQuery(e.target.value)}/>
      <div className="pool-filters">
        <SearchableSelect className="nov-field" ariaLabel="Rol del personal" showSearch={false} value={p.role} onChange={p.onRole} options={[{value:'',label:'Todos los roles asignables'},...p.roles.map(item=>({value:item.code,label:item.label==='Agente de Consola de Monitoreo Senior'?'Monitorista':item.label==='Responsable de Punto'?'Agente de Seguridad':item.label}))]}/>
        <SearchableSelect className="nov-field" ariaLabel="Disponibilidad del personal" showSearch={false} value={p.availability} onChange={p.onAvailability} options={[{"value":"","label":"Todos"},{"value":"AVAILABLE","label":"Disponibles"},{"value":"MEDICAL_LEAVE","label":"Permiso médico"},{"value":"PERMISSION","label":"Permisos generales"},{"value":"VACATION","label":"Vacaciones"},{"value":"REQUIRED_CHANGE","label":"Cambio requerido"},{"value":"OUTGOING","label":"Transferencias salientes"},{"value":"INCOMING","label":"Transferencias entrantes"}]}/>
      </div>
      <div className="personnel-table-head">{PERSONNEL_SORT_COLUMNS.map(({key,label})=><button key={key} type="button" className={p.sort.key===key?'active':''} onClick={()=>p.onSort(key)} aria-pressed={p.sort.key===key} aria-label={`Ordenar por ${label}; ${p.sort.key===key&&p.sort.direction==='ASC'?'descendente':'ascendente'}`}><span>{label}</span><span className="personnel-sort-indicator" aria-hidden="true">{p.sort.key===key?(p.sort.direction==='ASC'?<ArrowUp size={12}/>:<ArrowDown size={12}/>):<ArrowUpDown size={12}/>}</span></button>)}</div>
      <div className="personnel-list personnel-table-body" ref={p.listRef} onScroll={p.onScroll}>
        {p.personnel.map(person=><PersonnelRow key={person.employeeId} p={person} selected={p.selectedEmployeeId===person.employeeId} canEdit={p.canEdit} actions={p.actions}/>)}
        {!p.loading&&!p.personnel.length&&<div className="pool-empty">No hay personal para estos filtros.</div>}
      </div>
      <div className="pool-foot">SIC: Recursos Humanos (local) · solo lectura</div>
    </>}
  </aside>;
}

export default memo(PersonnelPanel);
