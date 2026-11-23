import {StrictMode, useState} from 'react';
import {createRoot} from 'react-dom/client';
import {OperationalDrawer} from '../../src/components/OperationalDrawer';
import {ImageCarousel} from '../../src/components/ImageCarousel';
import SearchableSelect from '../../src/components/SearchableSelect';
import {useUnsavedChanges} from '../../src/ui/useUnsavedChanges';
import '../../src/ui/base.css';

function Fixture() {
  const [open,setOpen]=useState(false);
  const [dirty,setDirty]=useState(false);
  const [image,setImage]=useState(false);
  const {requestClose,confirmDialog}=useUnsavedChanges(dirty,()=>{setOpen(false);setDirty(false)});
  return <div className="cj-pilot">
    <button type="button" onClick={()=>setOpen(true)}>Abrir detalle</button>
    <button type="button">Acción de fondo</button>
    {open&&<OperationalDrawer title="Detalle de prueba" subtitle="Prueba aislada" onClose={()=>void requestClose()}>
      <label>Comentario<input aria-label="Comentario" onChange={event=>setDirty(Boolean(event.target.value))}/></label>
      <SearchableSelect ariaLabel="Ciudad" value="" options={[{value:'GYE',label:'Guayaquil'}]} onChange={()=>{}}/>
      <button type="button" onClick={()=>setImage(true)}>Ver foto</button>
      {image&&<ImageCarousel images={[{id:'1',label:'Foto de prueba',src:'data:image/svg+xml,%3Csvg xmlns="http://www.w3.org/2000/svg" width="20" height="20"/%3E'}]} index={0} onIndexChange={()=>{}} onClose={()=>setImage(false)}/>}
    </OperationalDrawer>}
    {confirmDialog}
  </div>;
}
createRoot(document.getElementById('root')!).render(<StrictMode><Fixture/></StrictMode>);
