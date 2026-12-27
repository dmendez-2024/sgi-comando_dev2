import DataTable from '../../../ui/DataTable';
import {DialogSurface} from '../../../ui/DialogSurface';
import {ArrowRightLeft,CheckCircle2,Clock3,History,MapPinned,ShieldCheck,X,XCircle} from 'lucide-react';
import {ROLE_LABEL,WEEKLY_REFERENCE_HOURS} from '../constants';
import {formatTenure} from '../lib/dates';
import {formatIdOutOf100} from '../lib/rules';
import {groupWorkedShifts,type WorkedShiftGroup} from '../lib/workedShifts';
import EmployeeAvatar from '../components/EmployeeAvatar';
import IdTrend from '../components/IdTrend';
import PathArrow from '../../../ui/PathArrow';
import {formatSkillPh,skillSourceText} from '../../../lib/format';

type Props={
  employee:any;canEdit:boolean;transferBusy:boolean;assignedHours:number;
  onClose:()=>void;onTransfer:()=>void;onReview:()=>void;onCancelTransfer:()=>void;onHistory:()=>void;
};

/** Expediente del colaborador con acciones de transferencia entre Compañías. */
export default function EmployeeModal({employee:e,canEdit,transferBusy,assignedHours,onClose,onTransfer,onReview,onCancelTransfer,onHistory}:Props){
  const t=e.transfer;
  // Solo las habilidades con puntaje recibido mayor a 0; las demás no aportan y llenan el panel de ceros.
  const habilidades=(e.skills??[]).filter((s:any)=>Number(s.level)>0);
  return <div className="modal-backdrop employee-modal-backdrop" onMouseDown={onClose}><DialogSurface className="employee-modal employee-modal-v04 transfer-enabled" label="Ficha del colaborador" onClose={onClose} onMouseDown={ev=>ev.stopPropagation()}>
    <button type="button" className="modal-close" aria-label="Cerrar ficha del colaborador" onClick={onClose}><X/></button>
    <div className="employee-profile-head transfer-enabled">
      <EmployeeAvatar employeeId={e.employeeId} photoKey={e.photoKey}/>
      <div className="employee-profile-copy"><h2>{e.fullName}</h2><strong>{ROLE_LABEL[e.roleCode]??e.roleCode}</strong><span>Estado: Activo · Fuente: SIC: Recursos Humanos (local)</span></div>
      <div className={`employee-company-actions ${t?'has-transfer':''}`}>
        <div className="employee-company-action-copy"><span className="movement-icon"><ArrowRightLeft size={22}/></span><div><strong>{t?t.direction==='INCOMING'?'Transferencia entrante':'Transferencia saliente':'Movimiento entre Compañías'}</strong><small>{t?<>{t.originCompanyName} <PathArrow/> {t.destinationCompanyName}</>:'Transfiere a esta persona a otra Compañía dentro del grupo SGI.'}</small></div></div>
        <div className="movement-actions">
          {!t&&canEdit&&<button type="button" className="movement-primary" onClick={onTransfer}><ArrowRightLeft size={15}/>Transferir a otra Compañía</button>}
          {t?.direction==='INCOMING'&&t.status==='PENDING_ACCEPTANCE'&&canEdit&&<button type="button" className="movement-primary" onClick={onReview}><CheckCircle2 size={15}/>Revisar transferencia</button>}
          {t?.direction==='OUTGOING'&&t.status==='PENDING_ACCEPTANCE'&&canEdit&&<button type="button" className="movement-danger" onClick={onCancelTransfer} disabled={transferBusy}><XCircle size={15}/>Anular transferencia</button>}
          {t?.status==='ACCEPTED_PENDING_EFFECTIVE'&&<span className="movement-pending">Aceptada · pendiente de hacerse efectiva</span>}
          <button type="button" className="movement-history" onClick={onHistory}><History size={15}/>Ver historial</button>
        </div>
      </div>
      <div className="employee-id-current"><b>{formatIdOutOf100(e.idScore)}</b><span>ID actual</span></div>
    </div>
    <div className="employee-stats-row"><div><MapPinned size={18}/><strong>{formatTenure(e.employmentStartDate)}</strong><span>Antigüedad</span></div><div><ShieldCheck size={18}/><strong>{e.companyName??'—'}</strong><span>Compañía primaria</span></div><div><Clock3 size={18}/><strong>{e.preferredShift??'—'}</strong><span>Turno preferido</span></div></div>
    <div className="employee-modal-grid"><section><h3>Evolución del ID (/100)</h3><IdTrend points={e.idTrend}/></section><section><h3>Habilidades (0–5)</h3><p>{skillSourceText(e.skillsSource)}</p>{habilidades.length?<div className="skills-grid">{habilidades.map((s:any)=><div key={s.code}><span>{s.label}</span><b>{formatSkillPh(s.level)}</b><i><u style={{width:`${Math.min(100,Number(s.level)*20)}%`}}/></i></div>)}</div>:<p>Ninguna habilidad con puntaje mayor a 0.</p>}</section></div>
    <div className="employee-detail-panels"><section><h3>Cursos realizados</h3><p>Sin cursos registrados.</p></section><section><h3>Insignias</h3><p>Sin insignias registradas.</p></section><section><h3>Condecoraciones</h3><p>Sin condecoraciones registradas.</p></section><section><h3>Comentarios del supervisor</h3><p>Sin comentarios registrados.</p></section></div>
    <section className="recent-assignments"><h3>Puntos / Puestos donde ha trabajado</h3><DataTable<WorkedShiftGroup> caption="Puntos y puestos donde ha trabajado"
      rows={groupWorkedShifts(e.recentAssignments)} getRowId={(_, index) => index}
      emptyMessage="Sin asignaciones recientes."
      columns={[
        {id: "post", header: "Puesto", cell: a => <><b>{a.postCode}</b> · {a.postName}</>},
        {id: "shift", header: "Turno", cell: a => a.shiftName},
        {id: "count", header: "Turnos", align: "end", cell: a => a.count},
        {id: "dates", header: "Fechas", cell: a => a.dates},
        {id: "status", header: "Estado", cell: a => a.status}
      ]}/></section>
    <div className="employee-availability"><strong>Disponibilidad actual</strong><span>{t?'Transferencia en proceso':`${Math.max(0,WEEKLY_REFERENCE_HOURS-assignedHours)} h libres / ${WEEKLY_REFERENCE_HOURS} h`}</span></div>
  </DialogSurface></div>;
}
