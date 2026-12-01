import {DialogSurface} from '../../../ui/DialogSurface';
import {AlertTriangle,ArrowRightLeft,Building2,CheckCircle2,Info,ShieldCheck,X,XCircle} from 'lucide-react';
import {ROLE_LABEL} from '../constants';
import {formatDateTime} from '../lib/dates';
import EmployeeAvatar from '../components/EmployeeAvatar';
import {toFixedDigits} from '../../../lib/format';

type Props={review:any;busy:boolean;onClose:()=>void;onReject:()=>void;onAccept:()=>void};

/** Revisión de una transferencia entrante: aceptar o rechazar. */
export default function TransferReviewModal({review,busy,onClose,onReject,onAccept}:Props){
  const {employee:e,transfer:t}=review;const role=ROLE_LABEL[e.roleCode]??e.roleCode;
  return <div className="modal-backdrop" onMouseDown={onClose}><DialogSurface label="Revisar transferencia" onClose={()=>{if(!busy)onClose()}} className="transfer-review-modal" onMouseDown={ev=>ev.stopPropagation()}>
    <button type="button" className="modal-close" aria-label="Cerrar revisar transferencia" onClick={onClose}><X/></button>
    <div className="transfer-modal-head"><h2>Revisar transferencia</h2><p>Revise los detalles de la transferencia entrante y decida si la acepta o la rechaza.</p></div>
    <div className="transfer-review-hero"><div className="review-person"><EmployeeAvatar employeeId={e.employeeId} photoKey={e.photoKey}/><div><h3>{e.fullName}</h3><strong>{role}</strong><span>ID: {(e.idScore==null?undefined:toFixedDigits(e.idScore,2))??'—'}</span></div></div><div className="review-route"><div><ShieldCheck size={28}/><span><strong>{t.originCompanyName}</strong><small>Compañía de origen</small></span></div><ArrowRightLeft size={27}/><div><Building2 size={28}/><span><strong>{t.destinationCompanyName}</strong><small>Compañía de destino</small></span></div></div></div>
    <div className="transfer-review-grid"><div><span>Colaborador</span><strong>{e.fullName}</strong><small>{role} · ID {(e.idScore==null?undefined:toFixedDigits(e.idScore,2))??'—'}</small></div><div><span>Observaciones</span><strong>{t.observations}</strong></div><div><span>Compañía origen</span><strong>{t.originCompanyName}</strong></div><div><span>Fecha de envío</span><strong>{formatDateTime(t.initiatedAt)}</strong></div><div><span>Compañía destino</span><strong>{t.destinationCompanyName}</strong></div><div><span>Iniciado por</span><strong>{t.initiatedBy}</strong></div><div><span>Motivo</span><strong>{t.reasonLabel}</strong><small>{t.reasonCode}</small></div><div><span>Estado</span><strong className="transfer-status-pending">Pendiente de aceptación</strong></div></div>
    <div className="transfer-consideration"><Info size={24}/><div><strong>Consideración operativa</strong><span>Si el colaborador se encuentra actualmente ejecutando un turno, la transferencia se hará efectiva al finalizar su turno en curso.</span><small>El colaborador mantendrá su asignación actual hasta el término del turno y se incorporará a la nueva Compañía en su próximo turno.</small></div></div>
    <div className="transfer-reject-warning"><AlertTriangle size={25}/><div><strong>¿Rechazar transferencia?</strong><span>Si rechazas la transferencia, el colaborador permanecerá en la Compañía de origen y las asignaciones futuras liberadas no se restaurarán automáticamente.</span></div></div>
    <div className="transfer-modal-actions"><button type="button" className="danger" disabled={busy} onClick={onReject}><XCircle size={16}/>Rechazar transferencia</button><button type="button" className="primary" disabled={busy} onClick={onAccept}><CheckCircle2 size={16}/>Aceptar transferencia</button></div>
  </DialogSurface></div>;
}
