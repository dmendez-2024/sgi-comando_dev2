import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
// Consola · reincidencias (observación 4 de Operaciones, 18/12): agentes distintos por identificador y detalle de cada uno.
const source=await readFile(new URL('../src/components/recurrenceAgents.ts',import.meta.url),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {agentsOf,agentKey}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);

test('QA10 · punto P con A, A, B y C: 3 agentes distintos; A con 2 casos',()=>{
  const cases=[{employeeId:'a',employeeName:'A',identification:'01'},{employeeId:'a',employeeName:'A',identification:'01'},
    {employeeId:'b',employeeName:'B',identification:'02'},{employeeId:'c',employeeName:'C',identification:null}];
  assert.deepEqual(agentsOf(cases).map(a=>[a.name,a.identification,a.count]),[['A','01',2],['B','02',1],['C',null,1]]);
});

test('dos homónimos con distinto identificador son dos agentes',()=>{
  const cases=[{employeeId:'x',employeeName:'Juan Pérez',identification:'0912345678'},{employeeId:'y',employeeName:'Juan Pérez',identification:'0987654321'},
    {employeeId:'x',employeeName:'Juan Pérez',identification:'0912345678'}];
  const agents=agentsOf(cases);
  assert.equal(agents.length,2);
  assert.deepEqual(agents.map(a=>[a.identification,a.count]),[['0912345678',2],['0987654321',1]]);
});

test('el detalle individual filtra exactamente los casos del agente elegido',()=>{
  const cases=[{employeeId:'x',employeeName:'Juan'},{employeeId:'y',employeeName:'Juan'},{employeeId:'x',employeeName:'Juan'}];
  const picked=agentsOf(cases)[0].key;
  assert.equal(cases.filter(c=>agentKey(c)===picked).length,2);
});

test('sin ficha (sin identificador) se agrupan por nombre y se rotulan',()=>{
  const agents=agentsOf([{employeeId:null,employeeName:null},{employeeName:null}]);
  assert.deepEqual(agents.map(a=>[a.name,a.count]),[['Agente sin ficha',2]]);
});
