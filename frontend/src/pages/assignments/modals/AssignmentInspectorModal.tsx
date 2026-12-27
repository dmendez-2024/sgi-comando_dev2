import {useId, useRef} from 'react';
import {createPortal} from 'react-dom';
import {X} from 'lucide-react';
import {ROLE_LABEL} from '../constants';
import {formatDateTime} from '../lib/dates';
import {formatIdOutOf100,tierMinimum} from '../lib/rules';
import EmployeeAvatar from '../components/EmployeeAvatar';
import IdTrend from '../components/IdTrend';
import {useModal} from '../../../ui/useModal';
import '../../../ui/Dialog.css';
import '../../../ui/DescriptionList.css';
import '../../../ui/StatusBadge.css';
import '../../../ui/Timeline.css';
import './AssignmentInspectorModal.css';

import {formatSkillPh,skillSourceText,compatibilityStatusText} from '../../../lib/format';

type Tone='success'|'warning'|'neutral';

/** Paso del historial, del más reciente al más antiguo (AssignmentHistory.Step). */
type HistoryStep={kind:'INITIAL'|'LATER'|'REASSIGNMENT'|'RELEASED'|'DRAFT';at:string|null;actor:string;agentName:string;previousAgentName:string|null;sameAgent:boolean;publishedBy:string|null;reason:string|null};

/**
 * Detalle de una asignación (CAJ-STD-UI-001 §5.14 diálogo md, §5.4 badges, §5.13 rejilla de datos, §5.20 historial).
 * Cabecera: foto, nombre, Rol y estado de CP e ID; cuerpo con secciones separadas por una línea (sin tarjetas dentro de
 * tarjetas). Se monta en #cj-layers; al abrir, el foco va al título; Escape cierra y el foco vuelve a lo que lo abrió.
 */
export type InspectorLocation={point:string;client:string;post:string;shift:string;date:string;time:string};

export default function AssignmentInspectorModal({inspector,postTier,location,onClose}:{inspector:any;postTier?:string|null;location?:InspectorLocation|null;onClose:()=>void}){
  const {employee,assignment,compatibility}=inspector;
  const role=ROLE_LABEL[employee.roleCode]??employee.roleCode;
  const titleId=useId();
  const dialogRef=useRef<HTMLDivElement>(null);
  const titleRef=useRef<HTMLHeadingElement>(null);

  const cp:number|null=compatibility.ic??null;
  const id:number|null=typeof assignment.idScore==='number'?assignment.idScore:null;
  const minimum=tierMinimum(postTier);
  const cpTone:Tone=cp==null?'neutral':cp>=100?'success':'warning';
  const idTone:Tone=id==null?'neutral':id>=minimum?'success':'warning';
  const skills:any[]=compatibility.skills??[];
  const status=employee.employmentStatus==='ACTIVE'?'Activo':employee.employmentStatus||'—';

  // Historial del más reciente al más antiguo (§5.20).
  const history:HistoryStep[]=compatibility.history??[];

  useModal(dialogRef,titleRef,onClose);

  const dialog=<div className="cj-dialog__layer">
    <div className="cj-dialog__backdrop" data-state="open" onMouseDown={onClose}/>
    <div ref={dialogRef} className="cj-dialog cj-asi-detail" data-state="open" role="dialog" aria-modal="true" aria-labelledby={titleId}>
      <header className="cj-dialog__header cj-asi-detail__header">
        <EmployeeAvatar employeeId={employee.employeeId} photoKey={employee.photoKey} alt={`Fotografía de ${employee.fullName}`}/>
        <div className="cj-asi-detail__heading">
          <p className="cj-asi-detail__eyebrow">Detalle de asignación</p>
          <h2 id={titleId} ref={titleRef} tabIndex={-1} className="cj-dialog__title">{employee.fullName}</h2>
          <p className="cj-asi-detail__subtitle">{role}</p>
          <div className="cj-asi-detail__badges">
            <span className={`cj-badge cj-badge--${cpTone}`}><span className="cj-badge__dot" aria-hidden="true"/><span className="cj-badge__label">CP {cp??'—'} %{cp!=null&&cp<100?' · bajo 100 %':''}</span></span>
            <span className={`cj-badge cj-badge--${idTone}`}><span className="cj-badge__dot" aria-hidden="true"/><span className="cj-badge__label">ID {formatIdOutOf100(id)}{id!=null&&id<minimum?` · mínimo ${formatIdOutOf100(minimum)}`:''}</span></span>
          </div>
        </div>
        <button type="button" className="cj-asi-detail__close" aria-label="Cerrar detalle de asignación" onClick={onClose}><X size={20} aria-hidden="true"/></button>
      </header>

      <div className="cj-dialog__body cj-asi-detail__body">
        {location&&<section className="cj-asi-detail__section" aria-labelledby={`${titleId}-where`}>
          <h3 id={`${titleId}-where`}>Dónde está asignado</h3>
          <dl className="cj-description-list">
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Punto</dt><dd className="cj-description-list__value">{location.point||'—'}{location.client?<small> · {location.client}</small>:null}</dd></div>
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Puesto</dt><dd className="cj-description-list__value">{location.post||'—'}</dd></div>
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Turno</dt><dd className="cj-description-list__value">{location.shift} · {location.time}</dd></div>
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Fecha</dt><dd className="cj-description-list__value">{location.date}</dd></div>
          </dl>
        </section>}

        <section className="cj-asi-detail__section" aria-labelledby={`${titleId}-person`}>
          <h3 id={`${titleId}-person`}>Resumen de la persona</h3>
          <dl className="cj-description-list">
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Estado</dt><dd className="cj-description-list__value">{status}</dd></div>
            <div className="cj-description-list__item"><dt className="cj-description-list__label">ID actual</dt><dd className="cj-description-list__value cj-description-list__value--numeric">{formatIdOutOf100(employee.idScore)}</dd></div>
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Turno preferido</dt><dd className="cj-description-list__value">{employee.preferredShift??'—'}</dd></div>
            <div className="cj-description-list__item"><dt className="cj-description-list__label">Rol</dt><dd className="cj-description-list__value">{role}</dd></div>
          </dl>
        </section>

        <section className="cj-asi-detail__section" aria-labelledby={`${titleId}-trend`}>
          <div className="cj-asi-detail__section-head"><h3 id={`${titleId}-trend`}>Evolución del ID (/100)</h3><span className="cj-asi-detail__note">Por período SMC</span></div>
          <IdTrend points={employee.idTrend} className="cj-asi-detail__trend" emptyClassName="cj-asi-detail__note"/>
        </section>

        <section className="cj-asi-detail__section" aria-labelledby={`${titleId}-cp`}>
          <div className="cj-asi-detail__section-head"><h3 id={`${titleId}-cp`}>Compatibilidad del Puesto</h3><span className="cj-asi-detail__cp">{cp??'—'} % <small>CP</small></span></div>
          <p className="cj-asi-detail__note">{skillSourceText(compatibility.skillsSource)}</p><p>{compatibilityStatusText(compatibility.calculationStatus)}</p><p>IC registrado: {compatibility.recordedIc==null?'—':`${compatibility.recordedIc}%`}</p>
          {skills.length
            ?<dl className="cj-asi-detail__skills">{skills.map(skill=><div key={skill.code} className="cj-asi-detail__skill">
                <dt>{skill.label}</dt>
                <dd><span className="cj-asi-detail__skill-value">{formatSkillPh(skill.actual)} / {formatSkillPh(skill.required)}</span><span className={`cj-badge cj-badge--${skill.meets?'success':'warning'}`}><span className="cj-badge__dot" aria-hidden="true"/><span className="cj-badge__label">{skill.meets?'Cumple':'Por debajo'}</span></span></dd>
              </div>)}</dl>
            :<p className="cj-asi-detail__empty">Sin habilidades evaluadas para este Puesto.</p>}
        </section>

        <section className="cj-asi-detail__section" aria-labelledby={`${titleId}-history`}>
          <h3 id={`${titleId}-history`}>Historial de esta asignación</h3>
          <ol className="cj-timeline">
            {history.map((step,index)=>{const reason=advanceText(step.reason);return <li key={index} className="cj-timeline__item">
              <span className={`cj-timeline__dot cj-timeline__dot--${step.kind==='INITIAL'?'success':step.kind==='DRAFT'?'warning':'info'}`} aria-hidden="true"/>
              <div className="cj-timeline__content">
                <span className="cj-timeline__title">{stepTitle(step)}</span>
                <span className="cj-timeline__meta">{formatDateTime(step.at??undefined)} · {step.actor}</span>
                <span className="cj-timeline__detail">{stepDetail(step)}</span>
                {reason&&<span className="cj-timeline__detail">{reason}</span>}
              </div>
            </li>})}
          </ol>
          {history.every(step=>step.kind==='INITIAL')&&<p className="cj-asi-detail__empty">Sin reasignaciones posteriores registradas.</p>}
        </section>
      </div>
    </div>
  </div>;

  return createPortal(dialog,document.getElementById('cj-layers')??document.body);
}

const STEP_TITLE:Record<HistoryStep['kind'],string>={INITIAL:'Asignación inicial',LATER:'Asignación posterior',REASSIGNMENT:'Reasignación',RELEASED:'Turno liberado',DRAFT:'Cambio en el Borrador'};
const stepTitle=(step:HistoryStep)=>step.kind!=='RELEASED'&&step.reason?.startsWith('ADELANTO')?'Adelanto de turno':STEP_TITLE[step.kind];

/** A quién asignó, quién tenía el turno antes y, si el cambio lo publicó otra persona, quién. */
function stepDetail(step:HistoryStep):string{
  const {agentName:agent,previousAgentName:before}=step;
  if(step.kind==='DRAFT')return `Propuso a ${agent}, sin publicar todavía${before&&!step.sameAgent?` · El turno publicado está asignado a ${before}`:''}.`;
  return [`${step.kind==='RELEASED'?'Retiró del turno':step.sameAgent?'Volvió a asignar':'Asignó'} a ${agent}`,before&&!step.sameAgent&&`Antes el turno estaba asignado a ${before}`,
    step.publishedBy&&`Cambio publicado por ${step.publishedBy}`].filter(Boolean).join(' · ')+'.';
}

/** Texto claro del motivo "ADELANTO · Consola · <tipo> · <código> · se liberó: <ISO turno>; …"; otros motivos pasan igual. */
function advanceText(reason?:string|null):string|null{
  if(!reason)return null;
  const m=/^ADELANTO · (.+?) · (.+?) · (.+?) · se liberó: (.+)$/.exec(reason);
  if(!m)return reason;
  const [,origin,type,code,freed]=m;
  const when=(iso:string)=>{const d=new Date(iso);return Number.isNaN(d.getTime())?iso:d.toLocaleString('es-EC',{weekday:'long',day:'numeric',month:'short',hour:'2-digit',minute:'2-digit',timeZone:'America/Guayaquil'})};
  const shifts=freed.split('; ').map(part=>{const s=/^(\S+Z)\s+(.*)$/.exec(part);return s?`${when(s[1])} · ${s[2]}`:part}).join('; ');
  return `Cubrió un turno desde ${origin} por el incidente ${code} (${type}). A cambio quedó libre su turno: ${shifts}.`;
}
