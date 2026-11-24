import {StrictMode,useState} from 'react';
import {createRoot} from 'react-dom/client';
import SearchableSelect,{type SearchableSelectOption} from '../../src/components/SearchableSelect';
import '../../src/ui/base.css';

const initial:SearchableSelectOption[]=[
  {value:'gye',label:'Guayaquil'},
  {value:'locked',label:'Opción no disponible',disabled:true},
  {value:'qui',label:'Quito'},
  {value:'san',label:'Sángolquí'},
];
function Fixture(){
  const [value,setValue]=useState('');
  const [count,setCount]=useState(0);
  const [options,setOptions]=useState(initial);
  const [disabled,setDisabled]=useState(false);
  const [status,setStatus]=useState('');
  const [parent,setParent]=useState('');
  return <main className="cj-pilot">
    <SearchableSelect ariaLabel="Ciudad" value={value} options={options} disabled={disabled} onChange={next=>{setValue(next);setCount(n=>n+1)}}/>
    <button type="button" onClick={()=>setOptions([{value:'new',label:'Nueva opción'},{value:'locked',label:'Bloqueada',disabled:true}])}>Cambiar opciones</button>
    <button type="button" onClick={()=>setOptions(initial.map(option=>({...option,disabled:true})))}>Deshabilitar opciones</button>
    <button type="button" onClick={()=>setDisabled(next=>!next)}>Alternar control</button>
    <output aria-label="Selección">{value}</output><output aria-label="Eventos">{count}</output>
    <SearchableSelect ariaLabel="Estado" showSearch={false} value={status} options={[{value:'',label:'Todos'},{value:'ACTIVE',label:'Activo'},{value:'INACTIVE',label:'Inactivo',disabled:true}]} onChange={setStatus}/>
    <output aria-label="Estado seleccionado">{status}</output>
    <SearchableSelect ariaLabel="Compañía" showSearch={false} value={parent} options={[{value:'',label:'Seleccione compañía'},{value:'A',label:'Compañía A'},{value:'B',label:'Compañía B'}]} onChange={next=>{setParent(next);setStatus('')}}/>
    <SearchableSelect ariaLabel="Estado dependiente" showSearch={false} value={status} disabled={!parent} options={[{value:'',label:parent?'Todos':'Seleccione compañía primero'},{value:'ACTIVE',label:'Activo'}]} onChange={setStatus}/>
  </main>;
}
createRoot(document.getElementById('root')!).render(<StrictMode><Fixture/></StrictMode>);
