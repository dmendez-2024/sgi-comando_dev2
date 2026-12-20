import {OBJECT_URL_REVOKE_MS} from '../ui/timing';
/**
 * Celda CSV entre comillas. Un texto que empieza con =, +, @, tabulación o retorno, o con - seguido de algo que no es un
 * número, se antepone con ' para que Excel no lo ejecute como fórmula; los números negativos se conservan.
 */
function csvCell(value:unknown):string {
  const text=String(value??'');
  const safe=/^[=+@\t\r]/.test(text)||/^-(?=[^\d.])/.test(text)?`'${text}`:text;
  return `"${safe.replaceAll('"','""')}"`;
}

/** CSV oriented to desktop Excel: UTF-16 LE BOM, explicit delimiter and Windows row endings. */
export function createExcelCsv(rows:readonly (readonly unknown[])[]):string {
  const content=rows.map(row=>row.map(value=>csvCell(value)).join(',')).join('\r\n');
  return 'sep=,\r\n'+content+'\r\n';
}

function utf16LeWithBom(content:string):Uint8Array<ArrayBuffer> {
  const bytes=new Uint8Array(2+content.length*2);
  bytes[0]=0xff;bytes[1]=0xfe;
  for(let index=0;index<content.length;index++){
    const code=content.charCodeAt(index);
    bytes[2+index*2]=code&0xff;
    bytes[3+index*2]=code>>8;
  }
  return bytes;
}

export function downloadCsv(filename:string,rows:readonly (readonly unknown[])[]):void {
  const bytes=utf16LeWithBom(createExcelCsv(rows));
  // BlobPart exige ArrayBuffer en la versión de TypeScript usada por el build Linux.
  const buffer=new ArrayBuffer(bytes.byteLength);
  new Uint8Array(buffer).set(bytes);
  const blob=new Blob([buffer],{type:'text/csv;charset=utf-16le;'});
  const url=URL.createObjectURL(blob);
  const link=document.createElement('a');
  link.href=url;
  link.download=filename;
  document.body.appendChild(link);
  try { link.click(); }
  finally {
    link.remove();
    window.setTimeout(()=>URL.revokeObjectURL(url),OBJECT_URL_REVOKE_MS);
  }
}

/** Una fila CSV con el mismo formato que {@link createExcelCsv} (sin salto final). */
function csvLine(row:readonly unknown[]):string {
  return row.map(value=>csvCell(value)).join(',');
}

/** Texto en UTF-16 LE sin BOM: cada bloque se convierte por separado y el archivo se arma al final. */
function utf16Le(content:string):ArrayBuffer {
  const buffer=new ArrayBuffer(content.length*2);
  const bytes=new Uint8Array(buffer);
  for(let index=0;index<content.length;index++){
    const code=content.charCodeAt(index);
    bytes[index*2]=code&0xff;
    bytes[index*2+1]=code>>8;
  }
  return buffer;
}

function saveBlob(filename:string,blob:Blob):void {
  const url=URL.createObjectURL(blob);
  const link=document.createElement('a');
  link.href=url;
  link.download=filename;
  document.body.appendChild(link);
  try { link.click(); }
  finally {
    link.remove();
    window.setTimeout(()=>URL.revokeObjectURL(url),OBJECT_URL_REVOKE_MS);
  }
}

/** Filas por petición: el máximo que acepta el servidor. */
export const EXPORT_BATCH=10_000;
/** Tope de registros por archivo: sobre esto se pide acotar fechas o filtros. */
export const EXPORT_MAX_RECORDS=200_000;

export type BatchExportResult={exported:number;total:number;truncated:boolean};

/**
 * Exporta todos los registros que cumplen los filtros en un solo CSV, pidiéndolos al servidor por bloques (la misma
 * página que usa la pantalla). Cada bloque se convierte a CSV y se descarta, así el navegador no guarda los datos de
 * todos los registros, solo el texto del archivo. Un registro que entra durante la exportación puede correr el orden:
 * los repetidos se descartan por id. Mismo formato que {@link downloadCsv} (UTF-16 LE con BOM, sep=, y CRLF).
 */
export async function exportCsvInBatches<T>(options:{
  filename:string;
  header:readonly unknown[];
  fetchPage:(offset:number,limit:number)=>Promise<{items:T[];total:number}>;
  idOf:(item:T)=>string;
  toRows:(item:T)=>readonly (readonly unknown[])[];
  onProgress?:(done:number,total:number)=>void;
  batchSize?:number;
  maxRecords?:number;
}):Promise<BatchExportResult> {
  const batch=options.batchSize??EXPORT_BATCH,max=options.maxRecords??EXPORT_MAX_RECORDS;
  const parts:BlobPart[]=[new Uint8Array([0xff,0xfe]),utf16Le('sep=,\r\n'+csvLine(options.header)+'\r\n')];
  const seen=new Set<string>();
  let total=0,offset=0;
  do {
    const page=await options.fetchPage(offset,Math.min(batch,max-offset));
    if(offset===0) total=page.total;
    if(!page.items.length) break;
    const lines:string[]=[];
    for(const item of page.items){
      const id=options.idOf(item);
      if(seen.has(id)) continue;
      seen.add(id);
      for(const row of options.toRows(item)) lines.push(csvLine(row));
    }
    if(lines.length) parts.push(utf16Le(lines.join('\r\n')+'\r\n'));
    offset+=page.items.length;
    options.onProgress?.(Math.min(seen.size,total),total);
  } while(offset<total&&offset<max);
  saveBlob(options.filename,new Blob(parts,{type:'text/csv;charset=utf-16le;'}));
  return {exported:seen.size,total,truncated:total>max};
}
