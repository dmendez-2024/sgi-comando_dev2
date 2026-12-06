import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/RemainingPages.css';
import {useEffect,useState} from 'react';
import {AlertTriangle,CheckCircle2,Lock,MapPin,Save} from 'lucide-react';
import {NumberInput} from '../ui/Field';
import {formatDateTime} from '../lib/format';
import {api,ApiError,isReadOnly} from '../api';
import {resetDefaultRadius} from '../components/RadiusField';
import {errorMessage as describeError} from '../lib/errors';

type Settings={defaultRadiusM:number;systemRadiusM:number;configured:boolean;updatedBy:string|null;updatedAt:string|null;canEdit:boolean;minRadiusM:number;maxRadiusM:number};
const errorText=(e:unknown)=>describeError(e);
const when=(iso:string)=>formatDateTime(iso);

/** Configuración → parámetros operativos de la instancia (país). Por ahora: radio GPS predeterminado de las fotos del agente. */
export default function SettingsPage(){
 const [s,setS]=useState<Settings|null>(null);const [radius,setRadius]=useState('');const [error,setError]=useState('');const [notice,setNotice]=useState('');const [saving,setSaving]=useState(false);
 const load=()=>api.evidenceLocationSettings().then(r=>{setS(r);setRadius(String(r.defaultRadiusM))}).catch(e=>setError(errorText(e)));
 useEffect(()=>{void load()},[]);
 const value=Number(radius);const canEdit=!!s&&s.canEdit&&!isReadOnly();
 const invalid=!s||!/^\d+$/.test(radius)||value<s.minRadiusM||value>s.maxRadiusM;
 const changed=!!s&&!invalid&&value!==s.defaultRadiusM;
 const save=async()=>{
  if(!s||invalid)return;setSaving(true);setError('');setNotice('');
  try{await api.saveEvidenceLocationSettings(value);resetDefaultRadius();await load();setNotice(`Radio predeterminado guardado: ${value} m.`)}
  catch(e){setError(errorText(e))}finally{setSaving(false)}
 };
 return <div className="settings-page nov-page cj-pilot ux-remaining-pilot">
  <div className="settings-intro"><h1 id="cj-page-title" tabIndex={-1}>Configuración</h1><p>Parámetros operativos de la instancia. Aplican a todos los Puntos y Puestos del país.</p></div>
  {error&&<div className="ser-error"><AlertTriangle size={16}/><span>{error}</span><button type="button" onClick={()=>setError('')}>Cerrar</button></div>}
  {notice&&<div className="posts-notice"><CheckCircle2 size={15}/><span>{notice}</span></div>}
  <section className="settings-card" aria-labelledby="settings-radius-title">
   <div className="settings-head"><span className="settings-icon"><MapPin size={18}/></span><div><h3 id="settings-radius-title">Radio GPS de las fotos del agente</h3>
    <p>Distancia máxima entre el GPS de la foto y la ubicación de referencia antes de marcar el aviso «Fuera del radio GPS» en Operación. Nunca bloquea al agente.</p></div></div>
   {!s?<p className="settings-loading">Cargando…</p>:<>
    <div className="settings-field">
     <NumberInput integer id="settings-radius" label="Radio predeterminado" end="m" value={radius} disabled={!canEdit||saving}
      error={invalid?`Ingrese un número entero entre ${s.minRadiusM} y ${s.maxRadiusM} m.`:undefined}
      help={invalid?undefined:`Entre ${s.minRadiusM} y ${s.maxRadiusM} m. En interiores el GPS del teléfono puede fallar por 30–80 m.`}
      onChange={e=>setRadius(e.target.value)} onKeyDown={e=>{if(e.key==='Enter')void save()}}/>
    </div>
    <dl className="settings-uses">
     <div><dt>Lo usan</dt><dd>Hitos de patrulla, consignas en modo «Coordenadas GPS» y Puestos (Bitácora y Relevo) que no tienen radio propio.</dd></div>
     <div><dt>Radio propio</dt><dd>Se define junto a la latitud y la longitud de cada Hito, consigna o Puesto, y tiene prioridad sobre este valor.</dd></div>
     <div><dt>Historial</dt><dd>Cada foto guarda el radio con que se evaluó: cambiarlo aquí no altera los avisos ya registrados.</dd></div>
     <div><dt>Estado</dt><dd>{s.configured&&s.updatedAt?`Configurado por ${s.updatedBy} · ${when(s.updatedAt)}`:`Sin configurar: rige el valor del sistema (${s.systemRadiusM} m).`}</dd></div>
    </dl>
    <div className="settings-actions">{canEdit?<button type="button" className="ser-action primary" disabled={!changed||saving} onClick={()=>void save()}><Save size={15}/>{saving?'Guardando…':'Guardar radio'}</button>
     :<p className="settings-readonly"><Lock size={14}/>{isReadOnly()?'Su rol es de solo lectura: puede ver este valor pero no cambiarlo.':'Solo Presidencia y las Direcciones de Operaciones o Nacional pueden cambiar este valor.'}</p>}</div>
   </>}
  </section>
 </div>;
}
