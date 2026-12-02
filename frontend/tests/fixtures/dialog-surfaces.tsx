import {StrictMode,useState} from 'react';
import {createRoot} from 'react-dom/client';
import {DialogSurface} from '../../src/ui/DialogSurface';
import TransferSendConfirm from '../../src/pages/assignments/modals/TransferSendConfirm';
import '../../src/styles.css';
import '../../src/ui/base.css';

// Confirmación real con datos ficticios: ningún botón ejecuta solicitudes a la API.
function Fixture(){
  const [open,setOpen]=useState(false),[confirm,setConfirm]=useState(false),[busy,setBusy]=useState(false);
  return <div className="cj-pilot">
    <button onClick={()=>setOpen(true)}>Abrir ficha de prueba</button><button>Acción de fondo</button>
    {open&&<div className="modal-backdrop"><DialogSurface className="employee-modal" label="Ficha de prueba" onClose={()=>setOpen(false)}>
      <h2>Ficha de prueba</h2><label>Comentario<input defaultValue="Borrador local"/></label>
      <button onClick={()=>{setBusy(false);setConfirm(true)}}>Abrir confirmación</button>
      <button onClick={()=>{setBusy(true);setConfirm(true)}}>Abrir confirmación ocupada</button>
      <button onClick={()=>setOpen(false)}>Cerrar ficha</button>
    </DialogSurface></div>}
    {confirm&&<TransferSendConfirm modal={{employee:{fullName:'Persona de prueba',companyName:'Origen'},destinationCompanyId:'destino'}} destinations={[{id:'destino',name:'Destino'}]} busy={busy} error="" onBack={()=>setConfirm(false)} onConfirm={()=>setConfirm(false)}/>}
  </div>;
}
createRoot(document.getElementById('root')!).render(<StrictMode><Fixture/></StrictMode>);
