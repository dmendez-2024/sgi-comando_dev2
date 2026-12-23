import {Check,TriangleAlert,X} from 'lucide-react';

import {formatSkillPh,skillSourceText,compatibilityStatusText} from '../../../lib/format';

/** Habilidades del guardia vs. las requeridas por el Puesto. */
export default function CompatibilityModal({data,onClose}:{data:any;onClose:()=>void}){
  return <div className="modal-backdrop" onMouseDown={onClose}><div className="compat-modal" onMouseDown={e=>e.stopPropagation()}>
    <button type="button" className="modal-close" onClick={onClose}><X/></button>
    <h2>Habilidades del guardia</h2><p>Nivel actual vs. requerido por el puesto {data.postCode}</p>
    <p>{skillSourceText(data.skillsSource)}</p><p>{compatibilityStatusText(data.calculationStatus)}</p><div className="compat-grid">{data.skills.map((s:any)=><div className="compat-skill" key={s.code}><div><strong>{s.label}</strong><span>Actual <b>{formatSkillPh(s.actual)}</b></span><span>Requerido <b>{formatSkillPh(s.required)}</b></span></div><div className={s.meets?'skill-ok':'skill-gap'}>{s.meets?<><Check size={12} aria-hidden="true"/>Cumple</>:<><TriangleAlert size={12} aria-hidden="true"/>Brecha</>}</div></div>)}</div>
    <div className="compat-footer"><div><strong>Cumplimiento general</strong><span>{data.skillsMet} de {data.skillsTotal} habilidades cumplen o superan el nivel requerido.</span></div><b>{data.compliancePct==null?'—':`${data.compliancePct}%`}</b><div className="ic-explain">IC actual: <strong>{data.ic==null?'—':`${data.ic}%`}</strong><span>IC registrado: {data.recordedIc==null?'—':`${data.recordedIc}%`}</span></div></div>
  </div></div>;
}
