import {DialogSurface} from '../../../ui/DialogSurface';
import {ArrowRightLeft,X} from 'lucide-react';
import {formatDateTime} from '../lib/dates';

const STATUS_LABEL:Record<string,string>={PENDING_ACCEPTANCE:'Pendiente de aceptación',ACCEPTED_PENDING_EFFECTIVE:'Aceptada · pendiente efectiva',EFFECTIVE:'Efectiva',REJECTED:'Rechazada'};

/** Historial de transferencias de Compañía del colaborador. */
export default function TransferHistoryModal({history,onClose}:{history:any[];onClose:()=>void}){
  return <div className="modal-backdrop" onMouseDown={onClose}><DialogSurface label="Historial de transferencias" onClose={onClose} className="transfer-history-modal" onMouseDown={e=>e.stopPropagation()}>
    <button type="button" className="modal-close" aria-label="Cerrar historial de transferencias" onClick={onClose}><X/></button>
    <div className="transfer-modal-head"><h2>Historial de transferencias</h2><p>Movimientos de Compañía registrados para el colaborador.</p></div>
    <div className="transfer-history-list">{history.length?history.map((t:any)=><article key={t.id}><div className="history-route"><strong>{t.originCompanyName}</strong><ArrowRightLeft size={15}/><strong>{t.destinationCompanyName}</strong></div><span className={`history-transfer-status ${String(t.status).toLowerCase()}`}>{STATUS_LABEL[t.status]??'Anulada'}</span><div><small>Motivo</small><b>{t.reasonLabel}</b></div><div><small>Enviada</small><b>{formatDateTime(t.initiatedAt)}</b></div><div><small>Iniciada por</small><b>{t.initiatedBy}</b></div>{t.observations&&<p>{t.observations}</p>}</article>):<div className="modal-empty">No existen transferencias registradas.</div>}</div>
  </DialogSurface></div>;
}
