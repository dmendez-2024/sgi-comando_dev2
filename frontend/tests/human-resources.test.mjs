import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
const source=await readFile(new URL('../src/lib/humanResources.ts',import.meta.url),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {hrParams,hrCsvText,hrCsvRow,hrRangeError,hrGenderLabel,hrGenderOptions,hrClamp}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);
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
test('rango de ID: de 0 a 10, hasta dos decimales, coma o punto y Desde menor o igual a Hasta',()=>{
  const ranges={ageFrom:'',ageTo:'',serviceFrom:'',serviceTo:'',serviceUnit:'YEARS'};
  assert.equal(hrRangeError({...ranges,idFrom:'',idTo:''}),'');
  assert.equal(hrRangeError({...ranges,idFrom:'7,5',idTo:'10'}),'');
  assert.equal(hrRangeError({...ranges,idFrom:'0',idTo:'8.25'}),'');
  for(const value of ['-1','10.5','11','abc','8.555'])assert.ok(hrRangeError({...ranges,idFrom:value}).startsWith('ID:'));
  assert.ok(hrRangeError({...ranges,idFrom:'9',idTo:'8'}).includes('Rango de ID'));
  const params=hrParams({...ranges,idFrom:'7.5',idTo:'9',clientId:'c1',pointId:'p1',postId:'s1',query:'',weekStart:'2026-12-07'},0,50);
  for(const [key,value] of Object.entries({idFrom:'7.5',idTo:'9',clientId:'c1',pointId:'p1',postId:'s1'}))assert.equal(params.get(key),value);
});
test('nivel de habilidad: de 0 a 5, pide la habilidad, y los valores se limitan al escribir',()=>{
  const ranges={ageFrom:'',ageTo:'',serviceFrom:'',serviceTo:'',serviceUnit:'YEARS'};
  assert.equal(hrRangeError({...ranges,skill:'ACCESS',skillFrom:'3',skillTo:'5'}),'');
  assert.ok(hrRangeError({...ranges,skill:'ACCESS',skillFrom:'5.5'}).startsWith('habilidad:'));
  assert.ok(hrRangeError({...ranges,skill:'ACCESS',skillFrom:'4',skillTo:'2'}).includes('Rango de habilidad'));
  assert.equal(hrRangeError({...ranges,skill:'',skillFrom:'3'}),'Seleccione la habilidad para filtrar por nivel.');
  assert.equal(hrClamp('15',10),'10');assert.equal(hrClamp('7',5),'5');assert.equal(hrClamp('-2',5),'0');
  assert.equal(hrClamp('4.5',5),'4.5');assert.equal(hrClamp('',10),'');
});
test('CSV mantiene datos desconocidos vacíos y evita fórmulas en texto externo',()=>{
  assert.equal(hrCsvText('=SUM(A1)'),"'=SUM(A1)");assert.equal(hrCsvText(' +593991234567'),"' +593991234567");
  assert.equal(hrCsvText('José'), 'José');assert.equal(hrCsvText(null),'');
  const row=hrCsvRow({name:'=FORMULA',identificationNumber:null,role:'AGENTE',company:'Compañía',cities:[],idScore:null,assignedHours:22,scheduledShifts:2,available:false,skills:[],unavailability:[],transferPending:true,utilization:{m7:{iu:50}}},{weekStart:'2026-12-07',weekEnd:'2026-12-13',referenceHours:44});
  assert.equal(row[2],"'=FORMULA");assert.equal(row[3],'');assert.equal(row[7],'');assert.equal(row[10],50);assert.equal(row[11],'No');assert.equal(row[14],'Sí');
  assert.equal(hrCsvRow({name:'X',role:'AGENTE',company:'C',cities:[],skills:[],unavailability:[],utilization:{m7:null}},{weekStart:'',weekEnd:''})[10],'Revisar');
});
test('género: traduce M/F, conserva otros códigos y marca el dato faltante',()=>{
  assert.equal(hrGenderLabel('M'),'Masculino');assert.equal(hrGenderLabel(' f '),'Femenino');
  assert.equal(hrGenderLabel('X'),'X');assert.equal(hrGenderLabel(null),'No disponible');
  assert.deepEqual(hrGenderOptions([{value:'F',label:'F'},{value:'M',label:'M'}]),[{value:'F',label:'Femenino'},{value:'M',label:'Masculino'}]);
});
