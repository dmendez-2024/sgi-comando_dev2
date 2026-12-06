import {useState} from 'react';
import {createRoot} from 'react-dom/client';
import {api} from '../../src/api';
import AssignmentsToolbar from '../../src/pages/assignments/components/AssignmentsToolbar';
import PublicationHistory from '../../src/pages/assignments/components/PublicationHistory';
import type {Plan} from '../../src/pages/assignments/types';

api.assignmentPublications=async()=>{const r=await fetch('/fixture-api/publications');return r.json()};
api.assignmentPublication=async(_id,version)=>{const r=await fetch(`/fixture-api/publications/${version}`);return r.json()};
const initial:Plan={id:'plan',companyId:'company',weekStart:'2026-12-07',status:'PUBLISHED',publicationVersion:1,publishedBy:'publicador-inicial',publishedAt:'2026-12-07T12:00:00-05:00',editableFrom:'2026-12-08'};
function Fixture(){
  const [plan,setPlan]=useState(initial);
  const readonly=new URLSearchParams(location.search).has('readonly');
  return <main><AssignmentsToolbar companyName="Compañía prueba" plan={plan} canEdit={!readonly} showCompanyFilter={false} companies={[]} companyId="company" onCompany={()=>{}}
    clients={[]} clientFilter="" onClient={()=>{}} points={[]} pointFilter="" onPoint={()=>{}} weekStart={plan.weekStart} minWeekStart="2026-12-07" maxWeekStart="2026-12-07" onWeek={()=>{}} onToday={()=>{}}
    saving={false} onSaveDraft={()=>{}} publishing={false} onPublish={()=>setPlan(p=>({...p,status:'PUBLISHED',publicationVersion:2,revisionId:null,publishedBy:'coordinador',modifiedBy:'asistente',modifiedAt:'2026-12-07T13:00:00-05:00'}))}
    onOpenRevision={()=>setPlan(p=>({...p,status:'DRAFT',revisionId:'draft'}))} onDiscardRevision={()=>setPlan(initial)} busy={false} refreshDisabled={false} onRefresh={()=>{}}/>
    <PublicationHistory plan={plan}/><output data-testid="plan">{JSON.stringify(plan)}</output>
  </main>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
