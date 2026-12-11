import {useState} from 'react';
import {createRoot} from 'react-dom/client';
import IncidentNotificationPanel,{type IncidentRecord} from '../../src/components/IncidentNotificationPanel';
import {api} from '../../src/api';
import '../../src/styles.css';
import '../../src/ui/base.css';
import '../../src/pages/ConsolaMonitor.css';

const types=[{id:'general',name:'Falta de uniforme'},{id:'programada',name:'Inasistencia programada'},{id:'efectiva',name:'Inasistencia efectiva'}];
const people=[{employeeId:'A',fullName:'Ana Persona'},{employeeId:'B',fullName:'Bruno Persona'},{employeeId:'C',fullName:'Carla Persona'}];
api.incidentCatalog=async()=>({categories:[{id:'category',systemKey:'SERVICE',name:'Servicio',
  subcategories:[{id:'subcategory',name:'Asistencia y Puntualidad',incidentTypes:types}]}],
  severities:[{id:'severity',systemKey:'MINOR',name:'Menor'}]});
api.operationCollaborators=async()=>{
  document.documentElement.dataset.collaboratorSource='shared';
  return people.map(person=>({...person,roleCode:'AGENTE',postName:'Garita',lastAt:'2026-12-03T15:00:00Z',source:'CURRENT_SHIFT'}));
};
api.operationProgrammedAbsenceOptions=async()=>{
  document.documentElement.dataset.collaboratorSource='programmed';
  return new URLSearchParams(location.search).has('empty')?[]:people.map(person=>({...person,roleCode:'AGENTE',postName:'Garita futura',lastAt:'2026-12-15T15:00:00Z',source:'UPCOMING_SHIFT'}));
};
api.operationEffectiveAbsenceOptions=async()=>{
  document.documentElement.dataset.collaboratorSource='effective';
  return people.map(person=>({...person,roleCode:'AGENTE',assignmentId:'assignment',shiftId:'shift',postId:'post',postCode:'G1',postName:'Garita',startsAt:'2026-12-03T15:00:00Z',endsAt:'2026-12-03T23:00:00Z'}));
};
const shift={id:'shift',startsAt:'2026-12-03T15:00:00Z',endsAt:'2026-12-03T23:00:00Z',
  candidates:[{employeeId:'R',fullName:'Reemplazante Rosa',roleCode:'AGENTE',group:1,lastPoint:'Punto',lastPost:'Garita'}]};
api.operationCoverageOptions=async()=>({currentShift:shift,nextShifts:[shift],currentShiftAllowed:true,futureShiftAllowed:true});
const locations=[{clientId:'client',client:'Cliente',pointId:'point',point:'Punto',postId:'post',postCode:'G1',post:'Garita',
  companyId:'company',company:'Compañía',companyCode:'CO',city:'Guayaquil'}];
const params=new URLSearchParams(location.search);
const type=types.find(item=>item.id===params.get('type'))??types[0];
const selected=(params.get('selected')??'').split(',').filter(Boolean);
const initial={title:'Caso de prueba',categoryCatalogId:'category',category:'SERVICE',categoryName:'Servicio',
  subcategoryCatalogId:'subcategory',subcategory:'Asistencia y Puntualidad',incidentTypeCatalogId:type.id,incidentType:type.name,
  severityCatalogId:'severity',severity:'MINOR',severityName:'Menor',clientId:'client',client:'Cliente',pointId:'point',point:'Punto',
  postId:'post',post:'Garita',companyId:'company',company:'Compañía',companyCode:'CO',city:'Guayaquil',
  collaboratorIds:selected,collaboratorNames:selected.map(id=>people.find(person=>person.employeeId===id)!.fullName),
  description:'Descripción de la prueba',resolution:'Resolución de la prueba',sanction:false,status:'DRAFT'} as IncidentRecord;
function Fixture(){
  const [saved,setSaved]=useState<IncidentRecord|null>(null);
  return <main className="cj-pilot csl-pilot">
    <IncidentNotificationPanel initial={initial} nextCode="INC-TEST" locations={locations} locationsLoading={false} locationsError=""
      onRetryLocations={()=>{}} onCancel={()=>{}} onSave={async record=>{setSaved(record);return record}}/>
    <output data-testid="saved">{saved?JSON.stringify(saved):''}</output>
  </main>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
