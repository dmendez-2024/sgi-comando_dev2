import {FileClock} from 'lucide-react';
import '@fontsource-variable/inter';
import '../ui/base.css';
import './Requerimientos.css';

// Pantalla informativa existente: sin controles, datos ni acciones nuevas.
export default function Requerimientos(){
  return <div className="cj-pilot req-page">
    <div className="req-page__card">
      <span className="req-page__icon" aria-hidden="true"><FileClock/></span>
      <h2>Requerimientos</h2>
      <p>Contrato funcional definido. Esta vertical se implementa en el siguiente incremento del baseline sin reabrir las decisiones congeladas.</p>
    </div>
  </div>;
}
