import assert from 'node:assert/strict';
import {test} from 'node:test';
import {readFileSync} from 'node:fs';
import ts from 'typescript';
const source=readFileSync(new URL('../src/lib/dashboardComparison.ts',import.meta.url),'utf8');
const js=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.ESNext,target:ts.ScriptTarget.ES2022}}).outputText;
const {dashboardComparison}=await import('data:text/javascript;base64,'+Buffer.from(js).toString('base64'));
test('variación relativa y flechas, incluido un porcentaje de rotación',()=>{
 assert.equal(dashboardComparison(8,10).text,'▼ 20.0%');
 assert.equal(dashboardComparison(215,200).text,'▲ 7.5%');
 assert.equal(dashboardComparison(2,4).text,'▼ 50.0%');
 assert.equal(dashboardComparison(10,10).text,'— 0.0%');
});
test('base cero no inventa porcentajes y muestra equilibrio real',()=>{
 assert.equal(dashboardComparison(1,0).text,'▲ Sin base porcentual');
 assert.equal(dashboardComparison(0,0).text,'— 0.0%');
});
test('una fuente ausente, sin evaluaciones o inválida no se convierte en comparación cero',()=>{
 for(const values of [[null,1],[1,undefined],[Infinity,1],[1,NaN],[1,-1]])assert.equal(dashboardComparison(...values).direction,'unavailable');
});
