import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
const source=await readFile(new URL('../src/lib/humanResources.ts',import.meta.url),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {hrParams,hrCsvText,hrCsvRow,hrRangeError,hrGenderLabel,hrGenderOptions}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);
test('consulta y exportación conservan filtros aplicados, página y tamaño',()=>{
  const params=hrParams({weekStart:'2026-12-07',query:'José & Pérez',companyId:'company',role:'AGENTE',city:'Guayaquil',id:'8.5',skill:'ACCESS',availability:'AVAILABLE'},2,500);
  assert.equal(params.get('q'),'José & Pérez');assert.equal(params.get('page'),'2');assert.equal(params.get('size'),'500');
  assert.equal(params.get('availability'),'AVAILABLE');assert.equal(params.has('query'),false);
});
test('rangos independientes: abiertos, cero, unidades y validación de enteros',()=>{
  const ranges={ageFrom:'',ageTo:'',serviceFrom:'',serviceTo:'',serviceUnit:'YEARS'};
  assert.equal(hrRangeError(ranges),'');
  assert.equal(hrRangeError({...ranges,ageFrom:'0',ageTo:'0',serviceUnit:'DAYS',serviceFrom:'15'}),'');
  assert.ok(hrRangeError({...ranges,ageFrom:'30',ageTo:'20'}).includes('Rango de edad'));
  assert.ok(hrRangeError({...ranges,serviceFrom:'18',serviceTo:'6',serviceUnit:'MONTHS'}).includes('Rango de servicio'));
  for(const value of ['-1','1.5','1e2','2147483648'])assert.ok(hrRangeError({...ranges,serviceTo:value}));
  assert.ok(hrRangeError({...ranges,serviceUnit:'HOURS'}));
  const params=hrParams({...ranges,ageFrom:'25',ageTo:'40',serviceFrom:'6',serviceTo:'18',serviceUnit:'MONTHS',query:'persona',weekStart:'2026-12-07'},0,500);
  for(const [key,value] of Object.entries({ageFrom:'25',ageTo:'40',serviceFrom:'6',serviceTo:'18',serviceUnit:'MONTHS'}))assert.equal(params.get(key),value);
});
test('CSV mantiene datos desconocidos vacíos y evita fórmulas en texto externo',()=>{
  assert.equal(hrCsvText('=SUM(A1)'),"'=SUM(A1)");assert.equal(hrCsvText(' +593991234567'),"' +593991234567");
  assert.equal(hrCsvText('José'), 'José');assert.equal(hrCsvText(null),'');
  const row=hrCsvRow({name:'=FORMULA',identificationNumber:null,role:'AGENTE',company:'Compañía',cities:[],idScore:null,assignedHours:22,scheduledShifts:2,available:false,skills:[],unavailability:[],transferPending:true},{weekStart:'2026-12-07',weekEnd:'2026-12-13',referenceHours:44});
  assert.equal(row[2],"'=FORMULA");assert.equal(row[3],'');assert.equal(row[7],'');assert.equal(row[10],50);assert.equal(row[11],'No');assert.equal(row[14],'Sí');
});
test('género: traduce M/F, conserva otros códigos y marca el dato faltante',()=>{
  assert.equal(hrGenderLabel('M'),'Masculino');assert.equal(hrGenderLabel(' f '),'Femenino');
  assert.equal(hrGenderLabel('X'),'X');assert.equal(hrGenderLabel(null),'No disponible');
  assert.deepEqual(hrGenderOptions([{value:'F',label:'F'},{value:'M',label:'M'}]),[{value:'F',label:'Femenino'},{value:'M',label:'Masculino'}]);
});
