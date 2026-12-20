import {useState} from 'react';
import {createRoot} from 'react-dom/client';
import Sidebar from '../../src/components/Sidebar';
import '../../src/styles.css';
import '../../src/ui/base.css';
import '../../src/ui/Shell.css';

/** Menú real sin sesión: permite verificar pantallas deshabilitadas (routes.ts § DISABLED_PAGES) en modo expandido y colapsado. */
function Fixture(){
  const [active,setActive]=useState('Dashboard');
  const compact=new URLSearchParams(location.search).get('compact')==='1';
  return <div className="app cj-pilot sgi-shell" data-sidebar-collapsed={compact}>
    <Sidebar active={active} onChange={setActive} uatTools={false} open={false} onClose={()=>{}} mobile={false} compact={compact} onToggle={()=>{}}/>
    <output data-testid="active">{active}</output>
  </div>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
