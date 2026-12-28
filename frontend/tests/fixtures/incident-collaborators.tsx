import {useState} from 'react';
import {createRoot} from 'react-dom/client';
import IncidentNotificationPanel,{coordinationLocation,type IncidentRecord,type LocationOption} from '../../src/components/IncidentNotificationPanel';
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
api.operationCoordinationAbsenceOptions=async(id,mode)=>{
  document.documentElement.dataset.collaboratorSource=`coordination-${mode}-${id}`;
  return [{employeeId:'S',fullName:id==='sup'?'Sara Supervisora':'Mario Monitor',roleCode:'CARGO',assignmentId:'as',shiftId:'shift',postId:id,postCode:'C1',postName:'Puesto',
    startsAt:'2026-12-03T15:00:00Z',endsAt:'2026-12-03T23:00:00Z',lastAt:'2026-12-03T15:00:00Z',source:'UPCOMING_SHIFT'}];
};
api.operationCoordinationCoverageOptions=async(id)=>{
  const own={...shift,candidates:id==='sup'?[{employeeId:'R2',fullName:'Supervisor Libre',roleCode:'SUPERVISOR_SEGURIDAD',group:3,lastPoint:'',lastPost:'',upcoming:[]}]:[]};
  return {currentShift:own,nextShifts:[own],currentShiftAllowed:true,futureShiftAllowed:true};
};
const locations:LocationOption[]=[{clientId:'client',client:'Cliente',pointId:'point',point:'Punto',postId:'post',postCode:'G1',post:'Garita',
  companyId:'company',company:'Compañía',companyCode:'CO',city:'Guayaquil'},
  ...(new URLSearchParams(window.location.search).has('coordination')?[
    coordinationLocation({id:'sup',code:'SUP-1',name:'Supervisión Norte',postType:'SUPERVISION',companyId:'company',company:'Compañía',companyCode:'CO'}),
    coordinationLocation({id:'mon',code:'MON-1',name:'Central',postType:'MONITORING',companyId:'company',company:'Compañía',companyCode:'CO'})]:[])];
const params=new URLSearchParams(location.search);
/** Lo que se envía al servidor, en orden: cada guardado y cada foto. */
const calls:unknown[]=[];
api.uploadIncidentImage=async(_id,section,id,file)=>{calls.push({foto:section});return {id,name:file.name,size:file.size,type:file.type}};
const type=types.find(item=>item.id===params.get('type'))??types[0];
const selected=(params.get('selected')??'').split(',').filter(Boolean);
const initial={title:'Caso de prueba',categoryCatalogId:'category',category:'SERVICE',categoryName:'Servicio',
  subcategoryCatalogId:'subcategory',subcategory:'Asistencia y Puntualidad',incidentTypeCatalogId:type.id,incidentType:type.name,
  severityCatalogId:'severity',severity:'MINOR',severityName:'Menor',clientId:'client',client:'Cliente',pointId:'point',point:'Punto',
  postId:'post',post:'Garita',companyId:'company',company:'Compañía',companyCode:'CO',city:'Guayaquil',
  collaboratorIds:selected,collaboratorNames:selected.map(id=>people.find(person=>person.employeeId===id)!.fullName),
  description:'Descripción de la prueba',resolution:'Resolución de la prueba',sanction:params.has('sanction'),...(params.has('case')?{nonComplianceId:'caso'}:{}),status:'DRAFT',
  ...(params.has('finalized')?{id:'incidente',code:'INC-1',status:'FINALIZED',clientId:'',client:'Coordinación',pointId:'',point:'Puestos de Coordinación',postId:'',post:'Supervisión Norte',coordinationPostId:'sup',
    targetShiftId:'shift',collaboratorIds:['S'],collaboratorNames:['Sara Supervisora']}:{}),
  ...(params.has('registered')?{sanctionEventId:'evento',sanctionSeverity:'HIGH',sanctionDescription:'Falta'}:{})} as IncidentRecord;
function Fixture(){
  const [saved,setSaved]=useState<IncidentRecord|null>(null);
  return <main className="cj-pilot csl-pilot">
    <IncidentNotificationPanel initial={initial} nextCode="INC-TEST" locations={locations} locationsLoading={false} locationsError=""
      onRetryLocations={()=>{}} onCancel={()=>{}} onSave={async record=>{calls.push({status:record.status,sanction:record.sanction,replacementEmployeeId:record.replacementEmployeeId,fotos:record.sanctionImages?.length??0});setSaved(record);return record}}/>
    <output data-testid="calls">{saved?JSON.stringify(calls):''}</output>
    <output data-testid="saved">{saved?JSON.stringify(saved):''}</output>
  </main>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
