import {DialogSurface} from '../../../ui/DialogSurface';
import {AlertTriangle,CheckCircle2,Info,Lock,XCircle} from 'lucide-react';
import type {TransferDecision} from '../types';

type Props={decision:TransferDecision;employeeName?:string;busy:boolean;error:string;onBack:()=>void;onConfirm:()=>void};

/** Confirmación de aceptar / rechazar / anular una transferencia. */
export default function TransferDecisionModal({decision,employeeName,busy,error,onBack,onConfirm}:Props){
  const {kind,transfer}=decision;
  return <div className="transfer-confirm-backdrop" onMouseDown={()=>!busy&&onBack()}><DialogSurface label={kind==='ACCEPT'?'Confirmar aceptación':kind==='REJECT'?'Confirmar rechazo':'Confirmar anulación'} onClose={()=>{if(!busy)onBack()}} className={`transfer-confirm-modal ${kind.toLowerCase()}`} onMouseDown={e=>e.stopPropagation()}>
    <div className="transfer-confirm-icon">{kind==='ACCEPT'?<CheckCircle2/>:kind==='REJECT'?<XCircle/>:<AlertTriangle/>}</div>
    <div className="transfer-confirm-copy">
      <h3>{kind==='ACCEPT'?'Confirmar aceptación':kind==='REJECT'?'Confirmar rechazo':'Confirmar anulación'}</h3>
      <p>{kind==='ACCEPT'?<>Va a aceptar la transferencia de <b>{employeeName??'este colaborador'}</b> desde <b>{transfer.originCompanyName}</b> hacia <b>{transfer.destinationCompanyName}</b>.</>:kind==='REJECT'?<>La transferencia será rechazada y el colaborador permanecerá en <b>{transfer.originCompanyName}</b>.</>:<>La transferencia pendiente será anulada y el colaborador volverá a quedar disponible en <b>{transfer.originCompanyName}</b>.</>}</p>
      {kind==='ACCEPT'&&<div className="transfer-confirm-warning"><Lock size={16}/><span>Después de aceptar, esta transacción no podrá anularse. Si existe un turno en ejecución, el cambio será efectivo al finalizarlo.</span></div>}
      {kind!=='ACCEPT'&&<div className="transfer-confirm-warning neutral"><Info size={16}/><span>Las asignaciones futuras liberadas al iniciar la transferencia no se restaurarán automáticamente.</span></div>}
      {error&&<div className="transfer-confirm-error"><AlertTriangle size={16}/><span>{error}</span></div>}
      <div className="transfer-confirm-actions"><button type="button" disabled={busy} onClick={onBack}>Volver</button><button type="button" disabled={busy} className={kind==='ACCEPT'?'primary':'danger'} onClick={onConfirm}>{busy?'Procesando…':kind==='ACCEPT'?'Sí, aceptar transferencia':kind==='REJECT'?'Sí, rechazar transferencia':'Sí, anular transferencia'}</button></div>
    </div>
  </DialogSurface></div>;
}
