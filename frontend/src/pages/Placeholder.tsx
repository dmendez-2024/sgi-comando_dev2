import { FileClock } from 'lucide-react';
import './Requerimientos.css';

export default function Placeholder({ name }: { name: string }) {
  return (
    <div className="cj-pilot req-page">
      <div className="req-page__card">
        <span className="req-page__icon" aria-hidden="true"><FileClock /></span>
        <h1 id="cj-page-title" tabIndex={-1}>{name}</h1>
        <p>Contrato funcional definido. Esta vertical se implementa en el siguiente incremento del baseline sin reabrir las decisiones congeladas.</p>
      </div>
    </div>
  );
}
