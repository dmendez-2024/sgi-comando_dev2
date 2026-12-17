import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
const transpile=async name=>ts.transpileModule(await readFile(new URL(`../src/lib/${name}.ts`,import.meta.url),'utf8'),{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const dataUrl=code=>`data:text/javascript;base64,${Buffer.from(code).toString('base64')}`;
const utilizationUrl=dataUrl(await transpile('utilization'));
const compiled=(await transpile('humanResources')).replace(/from\s+['"]\.\/utilization['"]/g,`from '${utilizationUrl}'`);
const {hrParams,hrCsvText,hrCsvRow,hrRangeError,hrGenderLabel,hrGenderOptions,hrClamp,hrUtilBadge,hrRotationLabel}=await import(dataUrl(compiled));
const {utilBadge,UTIL_FILTER_OPTIONS,utilCutNotices,utilStatusDetail,utilOtherNotes,utilNoteText}=await import(utilizationUrl);
const period=(utilization,status)=>({from:'2026-12-17',to:'2027-02-10',days:56,publishedDays:56,capacity:504,scheduled:utilization==null?0:504*utilization/100,utilization,underutilization:utilization==null?null:100-utilization,unscheduled:null,status});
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
  const row=hrCsvRow({name:'=FORMULA',identificationNumber:null,role:'AGENTE',company:'Compañía',cities:[],idScore:null,assignedHours:22,scheduledShifts:2,available:false,skills:[],unavailability:[],transferPending:true,utilization:{status:'CALCULADO',level:'significant',p56:period(50.004,'CALCULADO')}},{weekStart:'2026-12-07',weekEnd:'2026-12-13',referenceHours:44});
  assert.equal(row[2],"'=FORMULA");assert.equal(row[3],'');assert.equal(row[7],'');assert.equal(row[10],50);assert.equal(row[11],'No');assert.equal(row[14],'Sí');
  // Sin % oficial se exporta el estado, nunca un 0 inventado.
  const csvState=status=>hrCsvRow({name:'X',role:'AGENTE',company:'C',cities:[],skills:[],unavailability:[],utilization:{status,level:null,p56:period(null,status)}},{weekStart:'',weekEnd:''})[10];
  assert.equal(csvState('CAPACIDAD_NO_DETERMINADA'),'Capacidad no determinada');
  assert.equal(csvState('PROYECCION_INCOMPLETA'),'Proyección incompleta');
  // En conflicto el % existe pero no es oficial.
  assert.equal(hrCsvRow({name:'X',role:'AGENTE',company:'C',cities:[],skills:[],unavailability:[],utilization:{status:'REVISAR_CONFLICTO',level:'adequate',p56:period(98,'REVISAR_CONFLICTO')}},{weekStart:'',weekEnd:''})[10],'Revisar conflicto');
});
test('género: traduce M/F, conserva otros códigos y marca el dato faltante',()=>{
  assert.equal(hrGenderLabel('M'),'Masculino');assert.equal(hrGenderLabel(' f '),'Femenino');
  assert.equal(hrGenderLabel('X'),'X');assert.equal(hrGenderLabel(null),'No disponible');
  assert.deepEqual(hrGenderOptions([{value:'F',label:'F'},{value:'M',label:'M'}]),[{value:'F',label:'Femenino'},{value:'M',label:'Masculino'}]);
});
test('niveles de Gerencia: el % oficial muestra su nivel; sin % oficial se muestra el estado',()=>{
  assert.deepEqual(utilBadge('CALCULADO','moderate',90),{key:'moderate',label:'Subutilización moderada',short:'Subutilización moderada',note:'Capacidad aprovechable',tone:'warning'});
  assert.equal(utilBadge('SOBREASIGNACION','over',120).label,'Sobreasignación');
  assert.equal(utilBadge('REVISAR_CONFLICTO','adequate',98).label,'Revisar conflicto');
  assert.equal(utilBadge('CAPACIDAD_NO_DETERMINADA',null,null).key,null);
  assert.equal(hrUtilBadge({status:'CALCULADO',level:'none',p56:period(0,'CALCULADO')}).label,'Sin utilización');
  assert.equal(hrRotationLabel({rotation:null,unassigned:true}),'Sin puesto');
  assert.equal(hrRotationLabel({rotation:null,unassigned:false}),'Sin determinar');
  assert.deepEqual(UTIL_FILTER_OPTIONS.map(o=>o.value),['','none','critical','significant','moderate','adequate','over','PROYECCION_INCOMPLETA','CAPACIDAD_NO_DETERMINADA','NO_APLICA','REVISAR_CONFLICTO','SIN_CORTE']);
});
test('corte automático: muestra el último cálculo y avisa si el corte siguiente falló',()=>{
  const cut={id:'c',cutDate:'2026-12-17',slot:'14:00',periodStart:'2026-12-17',periodEnd:'2027-02-10',calculatedAt:'2026-12-17T19:03:00Z',processed:2400,failed:0,lastFailedDate:null,lastFailedSlot:null,lastFailedAt:null};
  const ok=utilCutNotices(cut);
  assert.equal(ok.info,'Último cálculo: 17/12/2026, 14:03 · Período: 17/12/2026 al 10/02/2027 · Próxima actualización: 02:00');
  assert.equal(ok.warning,null);
  const failed=utilCutNotices({...cut,lastFailedDate:'2026-12-18',lastFailedSlot:'02:00',lastFailedAt:'2026-12-18T07:00:00Z'});
  assert.equal(failed.warning,'No se pudo actualizar a las 02:00 del 18/12/2026; se muestra el cálculo anterior.');
  assert.ok(utilCutNotices(null).info.startsWith('Utilización en preparación'));
  assert.equal(utilBadge('SIN_CORTE',null,null).label,'Sin corte');
  // En la tabla, texto corto; el completo queda para la ayuda y la ficha.
  const nd=utilBadge('CAPACIDAD_NO_DETERMINADA',null,null);assert.equal(nd.short,'No determinada');assert.equal(nd.label,'Capacidad no determinada');
  assert.equal(utilBadge('PROYECCION_INCOMPLETA',null,null).short,'Incompleta');assert.equal(utilBadge('REVISAR_CONFLICTO','adequate',98).short,'Revisar');
});
test('ficha: el aviso dice la causa concreta y no repite las notas que explica',()=>{
  const base={status:'CAPACIDAD_NO_DETERMINADA',unassigned:true,from:'2026-12-17',to:'2027-02-10',days:56,company:'Galvarino',notes:['Sin asignación · capacidad horaria no determinada']};
  assert.equal(utilStatusDetail({...base,publishedDays:0}),'Galvarino no tiene plan de asignaciones publicado del 17/12/2026 al 10/02/2027, y el colaborador no tiene turnos en ese período. Sin turnos no se conoce su rotación, así que no se calcula su capacidad ni su %.');
  assert.ok(utilStatusDetail({...base,publishedDays:21}).startsWith('No tiene turnos publicados del 17/12/2026 al 10/02/2027 (su compañía tiene plan publicado en 21 de 56 días).'));
  assert.ok(utilStatusDetail({...base,unassigned:false,publishedDays:56,notes:['Puesto sin rotación: P-01 · Garita']}).startsWith('El puesto P-01 · Garita no tiene rotación configurada'));
  assert.equal(utilStatusDetail({...base,status:'PROYECCION_INCOMPLETA',publishedDays:4,published:{from:'2026-12-17',to:'2026-12-20',days:4,publishedDays:4,capacity:36,scheduled:36,utilization:100,underutilization:0,unscheduled:0,status:'CALCULADO'}}),
    'Solo hay turnos publicados hasta el 20/12/2026 (4 de 56 días). El porcentaje se calculará cuando se publiquen las semanas que faltan. Hasta esa fecha tiene 36 h asignadas de 36 h disponibles.');
  assert.equal(utilStatusDetail({...base,status:'CALCULADO',publishedDays:56}),null);
  assert.deepEqual(utilOtherNotes(['Sin asignación · capacidad horaria no determinada','Puesto observado: P-02 (formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉)']),['Puesto observado: P-02 (formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉)']);
});
test('notas en lenguaje del usuario: sin fórmulas ni fechas ISO',()=>{
  assert.equal(utilNoteText('Puesto observado: QA-DEV-FHE1 · Puesto QA Dev (formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉)'),
    'El puesto QA-DEV-FHE1 · Puesto QA Dev tiene su configuración por revisar. No afecta la utilización de este colaborador.');
  assert.equal(utilNoteText('Turnos cruzados: 6.00 h no se suman dos veces'),'Tiene turnos que se cruzan en el horario: 6 h se cuentan una sola vez.');
  assert.equal(utilNoteText('Turnos cruzados: 2.50 h no se suman dos veces'),'Tiene turnos que se cruzan en el horario: 2,5 h se cuentan una sola vez.');
  assert.equal(utilNoteText('Turnos en días sin capacidad (descanso, indisponibilidad o fuera de vigencia): 2026-12-23, 2026-12-24'),
    'Tiene turnos en días de descanso, de permiso o fuera de su contrato: 23/12/2026, 24/12/2026.');
  assert.ok(utilNoteText('Rotaciones incompatibles: 5-2, 6-2').startsWith('Tiene turnos en puestos con rotaciones distintas (5-2, 6-2)'));
});
