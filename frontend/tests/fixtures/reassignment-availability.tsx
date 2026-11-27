import {createRoot} from 'react-dom/client';
import {useState} from 'react';
import {api} from '../../src/api';
import {useEvaluation} from '../../src/pages/assignments/hooks/useEvaluation';
import type {WeekData} from '../../src/pages/assignments/types';
const weeks=[{plan:{id:'plan'}}] as WeekData[];
api.assignmentEvaluate=async(plan,employee)=>{
  const response=await fetch(`/fixture-api/evaluation?employee=${employee}`);
  return response.json();
};
function Fixture(){
  const [error,setError]=useState('');
  const evaluation=useEvaluation({windowData:weeks,onError:setError});
  return <main><button onClick={()=>evaluation.select('A')}>Evaluar A</button>
    <button onClick={()=>evaluation.select('B')}>Evaluar B</button>
    <button onClick={()=>{evaluation.invalidate('A');evaluation.refresh('B')}}>Reasignar a B</button>
    <output data-testid="state">{Array.from(evaluation.evaluations.values()).map(e=>e.state).join(',')}</output>
    <output data-testid="busy">{String(evaluation.evaluating)}</output><output data-testid="error">{error}</output>
  </main>;
}
createRoot(document.getElementById('root')!).render(<Fixture/>);
