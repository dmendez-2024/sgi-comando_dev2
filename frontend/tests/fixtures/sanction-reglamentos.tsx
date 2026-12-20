import {useState} from 'react';
import {createRoot} from 'react-dom/client';
import IncidentNotificationPanel,{type IncidentRecord} from '../../src/components/IncidentNotificationPanel';
import {SanctionDetailDrawer,type SanctionRow} from '../../src/components/SanctionReviewPanel';
import {api} from '../../src/api';
import '../../src/styles.css';
import '../../src/ui/base.css';
import '../../src/pages/ConsolaMonitor.css';
import '../../src/ui/OperationalPage.css';

const regulations=[
  {id:101,nombre:'Asistencia',descripcion:'Ausentarse del turno sin autorización',nivelFalta:'Media',porcentajeDescuento:5},
  {id:202,nombre:'  ',descripcion:'  Omitir el relevo asignado  ',nivelFalta:'Grave',porcentajeDescuento:null},
  {id:303,nombre:'Sin descripción',descripcion:null,nivelFalta:'  ',porcentajeDescuento:0},
  {id:404,nombre:null,descripcion:' ',nivelFalta:'Leve',porcentajeDescuento:null},
  {id:505,nombre:'Protección',descripcion:('Descripción extensa: cumplir el procedimiento operativo del puesto y reportar sus novedades. '.repeat(3)).trim(),nivelFalta:'Grave',porcentajeDescuento:10},
];
api.incidentDhoCatalog=async()=>regulations;
api.sanctionDhoCatalog=async()=>regulations;
api.sanction=async()=>({history:[]});
api.incidentCatalog=async()=>({categories:[{id:'category',systemKey:'SERVICE',name:'Servicio',subcategories:[
  {id:'subcategory',name:'Presentación Personal',incidentTypes:[{id:'type',name:'Falta de uniforme'}]},
]}],severities:[{id:'severity',systemKey:'MINOR',name:'Menor'}]});
api.operationCollaborators=async()=>[{employeeId:'A',fullName:'Ana Persona',roleCode:'AGENTE',postName:'Garita',lastAt:'2026-12-03T15:00:00Z',source:'EXECUTION'}];
api.operationCoverageOptions=async()=>({currentShift:null,nextShifts:[],currentShiftAllowed:true,futureShiftAllowed:true});
const locations=[{clientId:'client',client:'Cliente',pointId:'point',point:'Punto',postId:'post',postCode:'G1',post:'Garita',companyId:'company',company:'Compañía',companyCode:'CO',city:'Guayaquil'}];
const initial={title:'Incidente de prueba',categoryCatalogId:'category',category:'SERVICE',categoryName:'Servicio',
  subcategoryCatalogId:'subcategory',subcategory:'Presentación Personal',incidentTypeCatalogId:'type',incidentType:'Falta de uniforme',
  severityCatalogId:'severity',severity:'MINOR',severityName:'Menor',...locations[0],collaboratorIds:['A'],collaboratorNames:['Ana Persona'],
  description:'Descripción de prueba',resolution:'Resolución de prueba',sanction:true,sanctionSeverity:'LOW',sanctionDescription:'Fundamento de prueba',status:'DRAFT'} as unknown as IncidentRecord;
const sanction={id:'sanction-1',originType:'INCIDENT',originId:'incident-1',status:'PENDING_APPROVAL',severity:'HIGH',description:'Caso de prueba',
  occurredAt:'2026-12-03T15:00:00Z',createdAt:'2026-12-03T15:00:00Z',employeeId:'A',employeeName:'Ana Persona',emitterName:'Consola',
  companyId:'company',companyName:'Compañía',clientName:'Cliente',pointName:'Punto',postName:'Garita',impugnable:true,impugnationDueAt:null,
  deliveryStatus:'NOT_REQUIRED',approvedBy:null,approvedAt:null,reviewComment:null,imageCount:0,deliveryLastError:null,deliveryAttempts:0,
  deliverySentAt:null,deliveryIssue:false} as SanctionRow;

function Fixture(){
  const [saved,setSaved]=useState<unknown>(null);
  api.approveSanction=async(id,comment,reglamentoId)=>{setSaved({id,comment,reglamentoId});return {message:'Aprobada'}};
  return <main className="cj-pilot csl-pilot">
    {new URLSearchParams(location.search).get('screen')==='review'
      ?<SanctionDetailDrawer row={sanction} canReview onClose={()=>{}}/>
      :<IncidentNotificationPanel initial={initial} nextCode="INC-TEST" locations={locations} locationsLoading={false} locationsError=""
        onRetryLocations={()=>{}} onCancel={()=>{}} onSave={async record=>{setSaved(record);return record}}/>}
    <output data-testid="saved">{saved?JSON.stringify(saved):''}</output>
  </main>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
