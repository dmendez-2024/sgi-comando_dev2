process.env.TZ='America/Guayaquil';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
// Consola · reincidencias, QA11: dos antecedentes el mismo día, uno en el día del ticket y otro en el límite inicial.
// Gráfico (puntos por día), listado y total deben cuadrar sin perder ni correr fechas.
const source=await readFile(new URL('../src/components/recurrenceTimeline.ts',import.meta.url),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {recurrenceTimeline}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);

// Ticket del 17/12 a las 15:00; ventana de 30 días = [17/11 15:00, 17/12 15:00) como en el servidor (inicio incluido).
const from='2026-11-17T15:00:00-05:00',to='2026-12-17T15:00:00-05:00';
const cases=[
  {code:'LIM',at:'2026-11-17T15:00:00-05:00'}, // justo en el límite inicial
  {code:'D1',at:'2026-12-05T10:00:00-05:00'},{code:'D2',at:'2026-12-05T18:00:00-05:00'}, // dos el mismo día
  {code:'HOY',at:'2026-12-17T08:00:00-05:00'}, // el día del ticket, antes del ticket
];

test('el eje va del día del límite inicial al día del ticket, ambos incluidos',()=>{
  const t=recurrenceTimeline(from,to,cases);
  assert.equal(t.slots.length,31,'17/11 a 17/12 = 31 días');
  assert.match(t.range,/17 nov – 17 dic$/);
});

test('el antecedente del límite inicial queda en su propio día (no se corre al siguiente)',()=>{
  const t=recurrenceTimeline(from,to,cases);
  assert.equal(t.slots[0],'case');assert.equal(t.dayCounts[0],1);assert.match(t.tips[0],/17 nov: LIM/);
  assert.equal(t.dayCounts[1],0,'el 18/11 no tiene casos');
});

test('dos casos el mismo día comparten un punto y siguen contando dos',()=>{
  const t=recurrenceTimeline(from,to,cases);
  const day=18; // 5/12 es el día 18 desde el 17/11
  assert.equal(t.slots[day],'case');assert.equal(t.dayCounts[day],2);assert.equal(t.tips[day],'5 dic: D1, D2');
});

test('el caso del día del ticket comparte el punto «Actual» y el total cuadra con la lista',()=>{
  const t=recurrenceTimeline(from,to,cases);
  assert.equal(t.slots.at(-1),'now');assert.equal(t.dayCounts.at(-1),1);
  assert.equal(t.dayCounts.reduce((a,b)=>a+b,0),cases.length,'puntos = listado = total');
  assert.equal(t.caseDays,3);assert.match(t.range,/^4 casos en 3 días · /);
});
