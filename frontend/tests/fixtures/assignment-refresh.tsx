import {useState} from 'react';
import {createRoot} from 'react-dom/client';
import {api} from '../../src/api';
import {useAssignmentWeeks} from '../../src/pages/assignments/hooks/useAssignmentWeeks';
import MatrixCell,{type CellActions} from '../../src/pages/assignments/components/MatrixCell';
import type {Assignment,WeekData} from '../../src/pages/assignments/types';

api.assignmentWeek=async(company,week)=>{
  const response=await fetch(`/fixture-api/weeks?company=${company}&week=${week}`);
  if(!response.ok)throw new Error('Sin conexión');
  return response.json();
};
const actions:CellActions={hover(){},cellMouseDown(){},cellMouseEnter(){},dragOverCell(){},dragLeaveCell(){},dropOnCell(){},cardClick(){},cardDragStart(){},cardDragEnd(){},removeAssignment(){},startFill(){}};
function Fixture(){
  const [companyId,setCompanyId]=useState('A');
  const [errors,setErrors]=useState('');
  const {week,load,patchAssignments,fetching}=useAssignmentWeeks({companyId,user:'coord',currentWeek:'2026-11-23',visibleStarts:['2026-11-23'],fetchStarts:['2026-11-23'],onError:setErrors});
  const dates=['2026-11-24','2026-11-25','2026-11-26','2026-11-27'];
  const post=week?.posts[0];
  const patch=()=>{const current=week?.assignments.find(a=>a.shiftOccurrenceId==='unchanged');if(current)patchAssignments([{...current,employeeName:'Agente nuevo',effectiveEmployeeId:'new-person'} as Assignment])};
  return <main><p data-testid="state">{week?.plan.status}</p><p data-testid="busy">{String(fetching)}</p><p data-testid="errors">{errors}</p>
    <button onClick={()=>void load(['2026-11-23'],true)}>Actualizar</button><button onClick={patch}>Asignar localmente</button><button onClick={()=>setCompanyId('B')}>Compañía B</button>
    {post&&dates.map(date=>{const shift=week?.shifts.find(s=>s.localDate===date);return <section key={date} data-date={date}><h2>{date}</h2><MatrixCell date={date} past={false} copyClass="" post={post} shift={shift} assignment={week?.assignments.find(a=>a.shiftOccurrenceId===shift?.id)} selected={false} bottomRight={false} editable={true} bulkOk={false} canEdit={true} dragOver={false} fillDragging={false} fillTarget={false} actions={actions}/></section>})}
    <output data-testid="data">{JSON.stringify(week as WeekData)}</output>
  </main>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
