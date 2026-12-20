import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
// Consola · exportación CSV (documento de Consola, apartado 7 y QA12): selección completa por lotes, sin tope de 10.000,
// protección contra fórmulas de Excel y error explícito si un lote falla (no se descarga un archivo parcial).
const source=(await readFile(new URL('../src/utils/exportCsv.ts',import.meta.url),'utf8'))
  .replace(/^import \{OBJECT_URL_REVOKE_MS\} from '\.\.\/ui\/timing';/m,'const OBJECT_URL_REVOKE_MS=0;');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {createExcelCsv,exportCsvInBatches,EXPORT_BATCH}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);

let saved=null;
globalThis.window={setTimeout:()=>0};
globalThis.document={createElement:()=>({click(){},remove(){}}),body:{appendChild(){}}};
URL.createObjectURL=blob=>{saved=blob;return 'blob:test'};
URL.revokeObjectURL=()=>{};
const lines=async blob=>new TextDecoder('utf-16le').decode(new Uint8Array(await blob.arrayBuffer()).slice(2)).split('\r\n').filter(Boolean);

test('una celda que Excel tomaría como fórmula se antepone con apóstrofo; los negativos se conservan',()=>{
  const csv=createExcelCsv([['=SUMA(A1)','+57 999','@ruta','\tx','-3','-2.5','-texto','normal','con "comillas"']]);
  assert.equal(csv.split('\r\n')[1],`"'=SUMA(A1)","'+57 999","'@ruta","'\tx","-3","-2.5","'-texto","normal","con ""comillas"""`);
});

for(const n of [0,1,9_999,10_000,10_001,25_003]){
  test(`exporta las ${n} filas completas, por lotes de ${EXPORT_BATCH}, sin repetir ni perder IDs`,async()=>{
    saved=null;const calls=[];
    const result=await exportCsvInBatches({filename:'x.csv',header:['ID','Estado'],idOf:r=>r.id,toRows:r=>[[r.id,r.estado]],
      fetchPage:async(offset,limit)=>{calls.push([offset,limit]);return {items:Array.from({length:Math.max(0,Math.min(limit,n-offset))},(_,i)=>({id:`C-${offset+i}`,estado:'Pendiente'})),total:n}}});
    assert.equal(result.exported,n);assert.equal(result.total,n);assert.equal(result.truncated,false);
    const rows=await lines(saved);
    assert.equal(rows[0],'sep=,');assert.equal(rows[1],'"ID","Estado"');
    const ids=rows.slice(2).map(r=>r.split(',')[0].replaceAll('"',''));
    assert.equal(ids.length,n);assert.equal(new Set(ids).size,n);
    assert.deepEqual(ids,Array.from({length:n},(_,i)=>`C-${i}`));
    assert.equal(calls.length,Math.max(1,Math.ceil(n/EXPORT_BATCH)));
  });
}

test('si un lote intermedio falla, la exportación termina con error y no se descarga un archivo parcial',async()=>{
  saved=null;
  await assert.rejects(exportCsvInBatches({filename:'x.csv',header:['ID'],idOf:r=>r.id,toRows:r=>[[r.id]],
    fetchPage:async offset=>{if(offset>0)throw new Error('500');return {items:Array.from({length:EXPORT_BATCH},(_,i)=>({id:`C-${i}`})),total:EXPORT_BATCH*2}}}));
  assert.equal(saved,null);
});
