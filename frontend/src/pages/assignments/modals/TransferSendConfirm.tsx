import {DialogSurface} from '../../../ui/DialogSurface';
import {AlertTriangle,ArrowRightLeft,Send} from 'lucide-react';

type Props={modal:any;destinations:any[];busy:boolean;error:string;onBack:()=>void;onConfirm:()=>void};

/** Confirmación antes de enviar la transferencia. */
export default function TransferSendConfirm({modal,destinations,busy,error,onBack,onConfirm}:Props){
  return <div className="transfer-confirm-backdrop" onMouseDown={()=>!busy&&onBack()}><DialogSurface label="Confirmar envío de transferencia" onClose={()=>{if(!busy)onBack()}} className="transfer-confirm-modal send" onMouseDown={e=>e.stopPropagation()}>
    <div className="transfer-confirm-icon"><ArrowRightLeft/></div>
    <div className="transfer-confirm-copy">
      <h3>Confirmar envío de transferencia</h3>
      <p>Está por iniciar la transferencia de <b>{modal.employee.fullName}</b>. La solicitud quedará pendiente hasta que la Compañía destino la acepte.</p>
      <div className="transfer-confirm-route"><span><small>Origen</small><strong>{modal.employee.companyName}</strong></span><ArrowRightLeft size={19}/><span><small>Destino</small><strong>{destinations.find((c:any)=>c.id===modal.destinationCompanyId)?.name??'—'}</strong></span></div>
      <div className="transfer-confirm-warning"><AlertTriangle size={16}/><span>Al enviar, las asignaciones futuras de la Compañía de origen se liberarán inmediatamente. Podrá anular la solicitud mientras siga pendiente; después de ser aceptada por el destino, la transacción será irreversible.</span></div>
      {error&&<div className="transfer-confirm-error"><AlertTriangle size={16}/><span>{error}</span></div>}
      <div className="transfer-confirm-actions"><button type="button" disabled={busy} onClick={onBack}>Volver</button><button type="button" disabled={busy} className="primary" onClick={onConfirm}><Send size={15}/>{busy?'Enviando…':'Sí, enviar transferencia'}</button></div>
    </div>
  </DialogSurface></div>;
}
