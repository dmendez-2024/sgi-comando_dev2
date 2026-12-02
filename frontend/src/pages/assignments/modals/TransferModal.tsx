import {DialogSurface} from '../../../ui/DialogSurface';
import {Info,Lock,Send,X} from 'lucide-react';
import {Select, Textarea} from '../../../ui/Field';
import SearchableSelect from '../../../ui/SearchableSelect';
import {ROLE_LABEL} from '../constants';
import EmployeeAvatar from '../components/EmployeeAvatar';
import {toFixedDigits} from '../../../lib/format';

type Props={modal:any;onChange:(next:any)=>void;destinations:any[];reasons:any[];busy:boolean;onClose:()=>void;onSubmit:()=>void};

/** Formulario para iniciar una transferencia de Compañía. */
export default function TransferModal({modal,onChange,destinations,reasons,busy,onClose,onSubmit}:Props){
  const e=modal.employee;
  return <div className="modal-backdrop" onMouseDown={onClose}><DialogSurface label="Transferir a otra Compañía" onClose={()=>{if(!busy)onClose()}} className="company-transfer-modal" onMouseDown={ev=>ev.stopPropagation()}>
    <button type="button" className="modal-close" aria-label="Cerrar transferir a otra compañía" onClick={onClose}><X/></button>
    <div className="transfer-modal-head"><h2>Transferir a otra Compañía</h2><p>Inicia la transferencia de una persona a otra Compañía. La transferencia quedará pendiente de aceptación.</p></div>
    <div className="transfer-person-card"><EmployeeAvatar employeeId={e.employeeId} photoKey={e.photoKey}/><div><h3>{e.fullName}</h3><strong>{ROLE_LABEL[e.roleCode]??e.roleCode}</strong><span>ID: {(e.idScore==null?undefined:toFixedDigits(e.idScore,2))??'—'} · Estado: Activo · Compañía actual: {e.companyName}</span></div></div>
    <div className="transfer-form-grid">
      <label><span>Compañía actual</span><div className="transfer-readonly"><span>{e.companyName}</span><Lock size={15}/></div></label>
      <label><span>Compañía destino</span><SearchableSelect ariaLabel="Compañía destino" value={modal.destinationCompanyId} onChange={value=>onChange({...modal,destinationCompanyId:value})} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Seleccione una Compañía…'},...destinations.map((c:any)=>({value:c.id,label:c.name}))]}/></label>
      <Select label="Motivo" value={modal.reasonCode} onChange={ev=>onChange({...modal,reasonCode:ev.target.value})} placeholder="Seleccione un motivo…" options={reasons.map((r:any)=>({value:r.code,label:r.label}))}/>
      <Textarea className="transfer-observations" label="Observaciones" maxLength={500} value={modal.observations} onChange={ev=>onChange({...modal,observations:ev.target.value})} placeholder="Agregue observaciones sobre la transferencia…"/>
    </div>
    <div className="transfer-steps"><div className="active"><b>1</b><strong>Origen</strong><span>{e.companyName}</span></div><i/><div><b>2</b><strong>Pendiente de aceptación</strong><span>Por la Compañía destino</span></div><i/><div><b>3</b><strong>Transferencia efectiva</strong><span>Persona en la nueva Compañía</span></div></div>
    <div className="transfer-info"><Info size={24}/><div><strong>Información importante</strong><ul><li>Al enviar la transferencia, las próximas asignaciones en la Compañía de origen se liberarán de inmediato.</li><li>La transferencia quedará pendiente de aceptación por parte de la Compañía destino.</li><li>Mientras esté pendiente, la transferencia puede ser anulada por la Compañía de origen.</li><li><b>Una vez que la Compañía destino acepte la transferencia, la transacción será irreversible.</b></li></ul></div></div>
    <div className="transfer-modal-actions"><button type="button" onClick={onClose}>Cancelar</button><button type="button" className="primary" disabled={busy||!modal.destinationCompanyId||!modal.reasonCode||!modal.observations.trim()} onClick={onSubmit}><Send size={16}/>{busy?'Enviando…':'Enviar transferencia'}</button></div>
  </DialogSurface></div>;
}
