import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
const source=await readFile(new URL('../src/ui/pagination.ts',import.meta.url),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {pageSlice,pageRange,pageNumbers,PAGE_SIZE}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);

test('20 por defecto; rangos y última página sin omitir ni repetir filas',()=>{
  const rows=Array.from({length:137},(_,i)=>i);
  assert.equal(PAGE_SIZE,20);
  for(const size of [20,50,100]){
    const pages=Math.ceil(rows.length/size);
    const slices=Array.from({length:pages},(_,page)=>pageSlice(rows,page,size));
    assert.deepEqual(slices.flatMap(slice=>slice.items),rows);
    assert.equal(slices.at(-1).to,137);
  }
  assert.deepEqual([pageRange(85,1,20).from,pageRange(85,1,20).to],[21,40]);
});
test('vacío, páginas fuera de rango y entradas inválidas',()=>{
  assert.deepEqual(pageSlice([],100).items,[]);
  assert.deepEqual([pageRange(0,100).from,pageRange(0,100).to],[0,0]);
  assert.equal(pageRange(85,100).current,4);
  assert.equal(pageRange(85,-1).current,0);
  assert.equal(pageRange(85,NaN,0).size,20);
});
test('hasta siete números; extremos y vecinas con elipsis para más páginas',()=>{
  assert.deepEqual(pageNumbers(3,7),[0,1,2,3,4,5,6]);
  assert.deepEqual(pageNumbers(0,20),[0,1,null,19]);
  assert.deepEqual(pageNumbers(10,20),[0,null,9,10,11,null,19]);
  assert.deepEqual(pageNumbers(19,20),[0,null,18,19]);
});
