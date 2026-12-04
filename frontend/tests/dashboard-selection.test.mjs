import assert from 'node:assert/strict';
import {test} from 'node:test';
import {readFileSync} from 'node:fs';
import ts from 'typescript';

// Execute the actual TypeScript helpers without a browser or generated workspace files.
const moduleUrl=source=>'data:text/javascript;base64,'+Buffer.from(ts.transpileModule(source,{
  compilerOptions:{module:ts.ModuleKind.ESNext,target:ts.ScriptTarget.ES2022},
}).outputText).toString('base64');
const formatUrl=moduleUrl(readFileSync(new URL('../src/lib/format.ts',import.meta.url),'utf8'));
const source=readFileSync(new URL('../src/lib/dashboardSelection.ts',import.meta.url),'utf8').replace("'./format'",JSON.stringify(formatUrl));
const {coverageShiftOptions,currentShiftStart,currentWeekStart,dashboardWindow,shiftLabel,SHIFT_MS}=await import(moduleUrl(source));

test('franjas: límites de 07:00, 19:00 y madrugada del día siguiente',()=>{
  for(const [now,start] of [
    ['2026-12-03T06:59:59-05:00','2026-12-03T00:00:00.000Z'],
    ['2026-12-03T07:00:00-05:00','2026-12-03T12:00:00.000Z'],
    ['2026-12-03T18:59:59-05:00','2026-12-03T12:00:00.000Z'],
    ['2026-12-03T19:00:00-05:00','2026-12-04T00:00:00.000Z'],
    ['2027-01-01T00:00:00-05:00','2027-01-01T00:00:00.000Z'],
  ]) assert.equal(currentShiftStart(new Date(now)),start);
});

test('nueve turnos consecutivos: cuatro antes, actual y cuatro después',()=>{
  const now=new Date('2026-12-03T23:00:00-05:00');
  const options=coverageShiftOptions(now),current=Date.parse(currentShiftStart(now));
  assert.equal(options.length,9);
  options.forEach((option,index)=>assert.equal(Date.parse(option.value),current+(index-4)*SHIFT_MS));
  assert.match(options[4].label,/Turno actual.*03.*Nocturno/);
  assert.equal(options.filter(option=>option.label.includes('Turno actual')).length,1);
});

test('nocturno identificado por inicio al cruzar mes, año y semana',()=>{
  assert.match(shiftLabel('2027-01-01T00:00:00Z'),/31.*2026.*Nocturno/);
  assert.equal(currentWeekStart(new Date('2026-12-07T02:00:00Z')),'2026-11-30');
  assert.equal(currentWeekStart(new Date('2026-12-07T05:00:00Z')),'2026-12-07');
});

test('ventanas completas de semana y turno, independientes de la zona del navegador',()=>{
  assert.deepEqual(dashboardWindow('2026-12-07',{view:'shift',shiftStart:'2026-12-07T00:00:00Z'}),{
    from:Date.parse('2026-12-07T00:00:00Z'),to:Date.parse('2026-12-07T12:00:00Z'),
  });
  assert.deepEqual(dashboardWindow('2026-11-30',{view:'week'}),{
    from:Date.parse('2026-11-30T05:00:00Z'),to:Date.parse('2026-12-07T05:00:00Z'),
  });
});
