import {StrictMode,useState} from 'react';
import {createRoot} from 'react-dom/client';
import TablePagination,{PAGE_SIZE,pageSlice} from '../../src/components/TablePagination';
import Supervisiones from '../../src/pages/Supervisiones';
import OperationPage from '../../src/pages/OperationPage';
import AccessControlLists from '../../src/pages/AccessControlLists';
import '../../src/ui/base.css';

function Local(){
  const [page,setPage]=useState(0),[size,setSize]=useState(PAGE_SIZE),[total,setTotal]=useState(137);
  const range=pageSlice(Array.from({length:total},(_,i)=>i+1),page,size);
  return <section className="cj-pilot">
    <button type="button" onClick={()=>{setTotal(15);setPage(0)}}>Aplicar filtro</button>
    <button type="button" onClick={()=>{setTotal(0);setPage(0)}}>Vaciar</button>
    <button type="button" onClick={()=>setTotal(37)}>Reducir total</button>
    <output aria-label="Filas visibles">{range.items.length}</output>
    <TablePagination total={total} page={range.current} size={size} onChange={setPage} onSizeChange={next=>{setSize(next);setPage(0)}}/>
  </section>;
}
const point={pointId:'point-test',pointName:'Punto de prueba',clientId:'client-test',clientName:'Cliente de prueba'};
function Fixture(){
  const [mode,setMode]=useState('local');
  return <main><nav aria-label="Escenario de prueba">{['local','supervisiones','operacion','accesos'].map(value=><button key={value} type="button" onClick={()=>setMode(value)}>{value}</button>)}</nav>
    {mode==='local'?<Local/>:mode==='supervisiones'?<Supervisiones/>:mode==='operacion'?<OperationPage point={point} onBack={()=>setMode('local')}/>:<AccessControlLists point={point} listType="WHITE" onBack={()=>setMode('local')}/>}
  </main>;
}
createRoot(document.getElementById('root')!).render(<StrictMode><Fixture/></StrictMode>);
