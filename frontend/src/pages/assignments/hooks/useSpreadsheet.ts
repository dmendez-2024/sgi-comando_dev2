import {useEffect,useRef,useState} from 'react';
import {api} from '../../../api';
import {addDays,formatDate,inDateRange} from '../lib/dates';
import {DRAFT_CLOSED_CODE,isFormTarget,normalizeName,sameSet} from '../lib/rules';
import {useLatest} from '../lib/useStableHandlers';
import type {Assignment,CellCoord,CellOp,ClipboardBlock,ClipboardCell,CopyMode,HistoryOperation,Personnel,Plan,Post,RowDef,SelectionBounds,Shift,SnapshotCell} from '../types';

type Ctx={
  today:string;rows:RowDef[];rowsByPost:Map<string,RowDef[]>;visiblePosts:Post[];personnel:Personnel[];
  shiftAt:Map<string,Shift>;shiftById:Map<string,Shift>;shiftByCoord:Map<string,Shift>;coordByShift:Map<string,CellCoord>;
  assignmentsByShift:Map<string,Assignment>;planByShift:Map<string,Plan>;
  bulkEditable:(shift:Shift)=>boolean;
  patchAssignments:(upserts?:Assignment[],removedShiftIds?:string[])=>void;
  applyPersonnelHourDiff:(before:SnapshotCell[],after:SnapshotCell[])=>void;
  setNotice:(message:string)=>void;setError:(message:string)=>void;
  /** El servidor rechazó celdas porque su Borrador ya se cerró: la pantalla debe recargar las semanas. */
  onDraftClosed:(message:string)=>void;
};

type BatchOp={planId:string;shiftOccurrenceId:string;employeeId?:string;sourceAssignmentId?:string;assignmentId?:string};
type CellChange={shift:Shift;employeeId?:string;sourceAssignmentId?:string};
type CellOutcome={ok:boolean;assignment?:Assignment};
const BATCH_SIZE=100;
/** Envía las celdas al servidor por lotes y en orden; si un lote entero falla, sus celdas cuentan como no aplicadas. */
async function runBatch(ops:BatchOp[]){
  const out:{ok:boolean;assignment?:Assignment;error?:any}[]=[];
  for(let i=0;i<ops.length;i+=BATCH_SIZE){const chunk=ops.slice(i,i+BATCH_SIZE);try{out.push(...(await api.assignmentBatch(chunk)).results)}catch{out.push(...chunk.map(()=>({ok:false})))}}
  return out;
}

/** Herramientas tipo Excel de la matriz (solo en Borrador): selección, copiar/pegar, copiar día/ciclo, rellenar, vaciar, deshacer/rehacer. */
export function useSpreadsheet(ctx:Ctx){
  const {today,rows,rowsByPost,visiblePosts,personnel,shiftAt,shiftById,shiftByCoord,coordByShift,assignmentsByShift,planByShift,bulkEditable,patchAssignments,applyPersonnelHourDiff,setNotice,setError,onDraftClosed}=ctx;
  const [selectedShiftIds,setSelectedShiftIds]=useState<Set<string>>(()=>new Set());
  const [selectionAnchorId,setSelectionAnchorId]=useState('');
  const [selecting,setSelecting]=useState(false);
  const [clipboard,setClipboard]=useState<ClipboardBlock|null>(null);
  const [copyMode,setCopyMode]=useState<CopyMode>('NONE');
  const [copySourceDate,setCopySourceDate]=useState('');
  const [copySourcePostId,setCopySourcePostId]=useState('');
  const [copyCycleLength,setCopyCycleLength]=useState(0);
  const [hoverDate,setHoverDate]=useState('');
  const [history,setHistory]=useState<HistoryOperation[]>([]);
  const [redoStack,setRedoStack]=useState<HistoryOperation[]>([]);
  const [fillDragging,setFillDragging]=useState(false);
  const [fillBlock,setFillBlock]=useState<ClipboardBlock|null>(null);
  const [fillTargetId,setFillTargetId]=useState('');
  const draftClosedRef=useRef('');

  const selectionBounds=(ids=selectedShiftIds):SelectionBounds|null=>{const coords=Array.from(ids).map(id=>coordByShift.get(id)).filter(Boolean) as CellCoord[];if(!coords.length)return null;return{minRow:Math.min(...coords.map(c=>c.rowIndex)),maxRow:Math.max(...coords.map(c=>c.rowIndex)),minDay:Math.min(...coords.map(c=>c.dayIndex)),maxDay:Math.max(...coords.map(c=>c.dayIndex))}};
  const selectRectangle=(fromId:string,toId:string,additive=false)=>{const a=coordByShift.get(fromId),b=coordByShift.get(toId);if(!a||!b)return;const minR=Math.min(a.rowIndex,b.rowIndex),maxR=Math.max(a.rowIndex,b.rowIndex),minD=Math.min(a.dayIndex,b.dayIndex),maxD=Math.max(a.dayIndex,b.dayIndex);setSelectedShiftIds(prev=>{const next=additive?new Set(prev):new Set<string>();for(let r=minR;r<=maxR;r++)for(let d=minD;d<=maxD;d++){const s=shiftByCoord.get(`${r}|${d}`);if(s)next.add(s.id)}return sameSet(prev,next)?prev:next})};
  const selectedSorted=()=>Array.from(selectedShiftIds).map(id=>shiftById.get(id)).filter(Boolean).sort((a,b)=>{const ca=coordByShift.get(a!.id)!,cb=coordByShift.get(b!.id)!;return ca.rowIndex-cb.rowIndex||ca.dayIndex-cb.dayIndex}) as Shift[];

  const makeClipboard=(ids=selectedShiftIds,label='Selección'):ClipboardBlock|null=>{
    const bounds=selectionBounds(ids);if(!bounds)return null;const cells:ClipboardCell[]=[];
    for(let r=bounds.minRow;r<=bounds.maxRow;r++)for(let d=bounds.minDay;d<=bounds.maxDay;d++){const s=shiftByCoord.get(`${r}|${d}`);if(!s)continue;const a=assignmentsByShift.get(s.id);cells.push({r:r-bounds.minRow,c:d-bounds.minDay,employeeId:a?.effectiveEmployeeId,sourceAssignmentId:a?.id,employeeName:a?.employeeName})}
    return{rows:bounds.maxRow-bounds.minRow+1,cols:bounds.maxDay-bounds.minDay+1,originRow:bounds.minRow,originDay:bounds.minDay,cells,label};
  };
  const copySelected=(enterTarget=false)=>{const block=makeClipboard();if(!block)return;setClipboard(block);setNotice(`${block.rows} × ${block.cols} copiado${enterTarget?'. Elija la celda superior izquierda de destino.':'.'}`);if(enterTarget)setCopyMode('SELECTION_TARGET');const byPos=new Map(block.cells.map(c=>[`${c.r}|${c.c}`,c]));const lines=Array.from({length:block.rows},(_,r)=>Array.from({length:block.cols},(_,c)=>byPos.get(`${r}|${c}`)?.employeeName??'').join('\t'));void navigator.clipboard?.writeText(lines.join('\n')).catch(()=>{})};

  /** Aplica las celdas en una petición por lote (antes era una petición por celda); devuelve el resultado de cada una, en el mismo orden. */
  const applyCells=async(cells:CellChange[]):Promise<CellOutcome[]>=>{
    const outcomes:CellOutcome[]=cells.map(()=>({ok:false}));const ops:BatchOp[]=[];const index:number[]=[];
    cells.forEach((c,i)=>{
      const plan=planByShift.get(c.shift.id);if(!plan||!bulkEditable(c.shift))return;
      if(c.employeeId){ops.push({planId:plan.id,shiftOccurrenceId:c.shift.id,employeeId:c.employeeId,sourceAssignmentId:c.sourceAssignmentId});index.push(i);return}
      const current=assignmentsByShift.get(c.shift.id);if(!current){outcomes[i]={ok:true};return}
      ops.push({planId:plan.id,shiftOccurrenceId:c.shift.id,assignmentId:current.id});index.push(i);
    });
    (await runBatch(ops)).forEach((r,k)=>{const i=index[k];const problem=r.error?.problems?.[0];if(problem?.code===DRAFT_CLOSED_CODE)draftClosedRef.current=problem.message;outcomes[i]=cells[i].employeeId?{ok:r.ok&&!!r.assignment,assignment:r.assignment}:{ok:r.ok}});
    return outcomes;
  };
  /** Cierra una herramienta masiva: informa el resultado y, si algún Borrador ya estaba cerrado, pide recargar (después de aplicar en memoria, para que la recarga gane). */
  const finish=(notice:string)=>{setNotice(notice);const closed=draftClosedRef.current;draftClosedRef.current='';if(closed)onDraftClosed(closed)};
  const snapshotFor=(shiftIds:string[]):SnapshotCell[]=>shiftIds.map(id=>{const a=assignmentsByShift.get(id);return{shiftId:id,employeeId:a?.effectiveEmployeeId,sourceAssignmentId:a?.id}});
  const pushHistory=(op:HistoryOperation)=>{setHistory(h=>[...h.slice(-39),op]);setRedoStack([])};

  /** Deshacer/Rehacer: aplica la foto guardada y actualiza en memoria (antes recargaba todas las semanas y el personal). */
  const applySnapshot=async(snapshot:SnapshotCell[],label:string)=>{
    let ok=0,fail=0;const before=snapshotFor(snapshot.map(cell=>cell.shiftId));const upserts:Assignment[]=[];const removed:string[]=[];const applied=new Map<string,SnapshotCell>();
    const cells=snapshot.flatMap(cell=>{const shift=shiftById.get(cell.shiftId);return shift?[{shift,employeeId:cell.employeeId,sourceAssignmentId:cell.sourceAssignmentId,cell}]:[]});fail+=snapshot.length-cells.length;
    (await applyCells(cells)).forEach((r,i)=>{const c=cells[i];if(!r.ok){fail++;return}if(r.assignment)upserts.push(r.assignment);else removed.push(c.shift.id);applied.set(c.shift.id,c.cell);ok++});
    patchAssignments(upserts,removed);applyPersonnelHourDiff(before,before.map(b=>applied.get(b.shiftId)??b));
    finish(`${label}: ${ok} celdas restauradas${fail?` · ${fail} no aplicadas`:''}.`);
  };
  const undo=async()=>{const op=history.at(-1);if(!op)return;setHistory(h=>h.slice(0,-1));setRedoStack(r=>[...r,op]);await applySnapshot(op.before,`Deshacer ${op.label}`)};
  const redo=async()=>{const op=redoStack.at(-1);if(!op)return;setRedoStack(r=>r.slice(0,-1));setHistory(h=>[...h,op]);await applySnapshot(op.after,`Rehacer ${op.label}`)};

  const applyExactCells=async(ops:CellOp[],label:string)=>{
    const unique=Array.from(new Map(ops.map(o=>[o.shift.id,o])).values());const before=snapshotFor(unique.map(o=>o.shift.id));const successful=new Map<string,{employeeId?:string;sourceAssignmentId?:string}>();const upserts:Assignment[]=[];const removed:string[]=[];let green=0,amber=0,red=0;
    (await applyCells(unique)).forEach((r,i)=>{const o=unique[i];if(!r.ok){red++;return}if(r.assignment){upserts.push(r.assignment);successful.set(o.shift.id,{employeeId:o.employeeId,sourceAssignmentId:o.sourceAssignmentId});if(r.assignment.warnings?.length)amber++;else green++}else{removed.push(o.shift.id);successful.set(o.shift.id,{});green++}});
    const after=before.map(b=>successful.has(b.shiftId)?{shiftId:b.shiftId,...successful.get(b.shiftId)!}:b);if(successful.size)pushHistory({label,before,after});patchAssignments(upserts,removed);applyPersonnelHourDiff(before,after);finish(`${label}: ${green+amber+red} procesadas · ${green} válidas · ${amber} por revisar · ${red} no permitidas.`);
  };
  const bulkDelete=async(shifts:Shift[],label:string)=>{const editable=shifts.filter(bulkEditable);const before=snapshotFor(editable.map(s=>s.id));const removedIds:string[]=[];let ok=0,fail=0;const assigned=editable.filter(s=>assignmentsByShift.has(s.id));(await applyCells(assigned.map(shift=>({shift})))).forEach((r,i)=>{if(r.ok){removedIds.push(assigned[i].id);ok++}else fail++});const removedSet=new Set(removedIds);const after=before.map(b=>removedSet.has(b.shiftId)?{shiftId:b.shiftId}:b);if(ok)pushHistory({label,before,after});applyPersonnelHourDiff(before,after);patchAssignments([],removedIds);finish(`${label}: ${ok} eliminadas${fail?` · ${fail} no permitidas`:''}.`);setSelectedShiftIds(new Set())};
  const deleteSelected=async()=>bulkDelete(selectedSorted(),'Vaciar selección');

  const applyBlockAt=async(targetShiftId:string,block:ClipboardBlock,label:string)=>{
    const anchor=coordByShift.get(targetShiftId);if(!anchor)return;const targets:Shift[]=[];const desired=new Map<string,ClipboardCell>();
    for(const c of block.cells){const s=shiftByCoord.get(`${anchor.rowIndex+c.r}|${anchor.dayIndex+c.c}`);if(s){targets.push(s);desired.set(s.id,c)}}
    const before=snapshotFor(Array.from(new Set(targets.map(s=>s.id))));let green=0,amber=0,red=0;const afterMap=new Map(before.map(b=>[b.shiftId,b]));const upserts:Assignment[]=[];const removed:string[]=[];
    (await applyCells(targets.map(s=>{const c=desired.get(s.id)!;return{shift:s,employeeId:c.employeeId,sourceAssignmentId:c.sourceAssignmentId}}))).forEach((r,i)=>{const s=targets[i],c=desired.get(s.id)!;if(!r.ok){red++;return}if(r.assignment){upserts.push(r.assignment);afterMap.set(s.id,{shiftId:s.id,employeeId:c.employeeId,sourceAssignmentId:c.sourceAssignmentId});if(r.assignment.warnings?.length)amber++;else green++}else{removed.push(s.id);afterMap.set(s.id,{shiftId:s.id});green++}});
    const after=before.map(b=>afterMap.get(b.shiftId)??b);if(green+amber)pushHistory({label,before,after});patchAssignments(upserts,removed);applyPersonnelHourDiff(before,after);finish(`${label}: ${green+amber+red} procesadas · ${green} válidas · ${amber} por revisar · ${red} no permitidas.`);setSelectedShiftIds(new Set(targets.map(s=>s.id)));
  };
  const pasteSelected=async()=>{if(!clipboard||!selectedShiftIds.size)return;const first=selectedSorted()[0];if(first)await applyBlockAt(first.id,clipboard,'Pegar')};

  const beginCellSelection=(shift:Shift,e:React.MouseEvent)=>{
    if(copyMode==='SELECTION_TARGET'&&clipboard){e.preventDefault();void applyBlockAt(shift.id,clipboard,'Pegar selección');setCopyMode('NONE');return}
    e.preventDefault();setSelecting(true);
    if(e.shiftKey&&selectionAnchorId){selectRectangle(selectionAnchorId,shift.id,e.ctrlKey||e.metaKey)}
    else if(e.ctrlKey||e.metaKey){setSelectedShiftIds(prev=>{const next=new Set(prev);if(next.has(shift.id))next.delete(shift.id);else next.add(shift.id);return next});setSelectionAnchorId(shift.id)}
    else{setSelectedShiftIds(prev=>prev.size===1&&prev.has(shift.id)?prev:new Set([shift.id]));setSelectionAnchorId(shift.id)}
  };
  const dragSelectionAcross=(shift:Shift)=>{if(fillDragging){setFillTargetId(shift.id);return}if(selecting&&selectionAnchorId)selectRectangle(selectionAnchorId,shift.id,false)};

  const copyDay=async(sourceDate:string,targetDate:string)=>{const ops:CellOp[]=[];for(const row of rows){const src=shiftAt.get(`${row.rowKey}|${sourceDate}`),dst=shiftAt.get(`${row.rowKey}|${targetDate}`);if(!src||!dst)continue;const a=assignmentsByShift.get(src.id);ops.push({shift:dst,employeeId:a?.effectiveEmployeeId,sourceAssignmentId:a?.id})}if(!ops.length){setNotice('No existen turnos equivalentes entre el día origen y el destino en el alcance visible.');return}await applyExactCells(ops,`Copiar día ${formatDate(sourceDate)} › ${formatDate(targetDate)}`)};
  const startCopyDay=()=>{setCopyMode('DAY_SOURCE');setCopySourceDate('');setCopySourcePostId('');setNotice('Copiar Día: elija el día origen. El perímetro discontinuo indica la selección de origen.')};
  const startCopyCycle=()=>{const active=selectionAnchorId||Array.from(selectedShiftIds)[0];const s=active?shiftById.get(active):undefined;const post=s?visiblePosts.find(p=>p.id===s.postId):undefined;if(!s||!post){setNotice('Seleccione primero una celda del Puesto cuyo ciclo desea copiar.');return}if(!post.cycleLengthDays){setError('SIC: Comercial no informó la longitud del ciclo para este Puesto. No se permite asumir 7 días.');return}setCopySourceDate(s.localDate);setCopySourcePostId(post.id);setCopyCycleLength(post.cycleLengthDays);setCopyMode('CYCLE_TARGET');setNotice(`Copiar Ciclo: ${post.rotationCode??'rotación'} = ${post.cycleLengthDays} días. Elija la fecha de inicio del ciclo destino.`)};
  const copyCycle=async(targetStart:string)=>{const ops:CellOp[]=[];for(const row of rowsByPost.get(copySourcePostId)??[])for(let i=0;i<copyCycleLength;i++){const src=shiftAt.get(`${row.rowKey}|${addDays(copySourceDate,i)}`),dst=shiftAt.get(`${row.rowKey}|${addDays(targetStart,i)}`);if(!src||!dst)continue;const a=assignmentsByShift.get(src.id);ops.push({shift:dst,employeeId:a?.effectiveEmployeeId,sourceAssignmentId:a?.id})}if(!ops.length){setNotice('No existen turnos equivalentes para replicar este ciclo en el destino elegido.');return}await applyExactCells(ops,`Copiar ciclo ${copyCycleLength} días`)};
  const startCopySelection=()=>{if(!selectedShiftIds.size){setNotice('Seleccione primero el bloque de turnos/fechas que desea copiar.');return}copySelected(true)};
  const cancelCopyMode=()=>{setCopyMode('NONE');setCopySourceDate('');setCopySourcePostId('');setCopyCycleLength(0);setHoverDate('')};
  const onDayHeaderClick=(date:string)=>{if(copyMode==='DAY_SOURCE'){setCopySourceDate(date);setCopyMode('DAY_TARGET');setNotice(`Día origen: ${formatDate(date)}. Elija ahora el día destino.`)}else if(copyMode==='DAY_TARGET'){if(date===copySourceDate)return;void copyDay(copySourceDate,date);cancelCopyMode()}else if(copyMode==='CYCLE_TARGET'){void copyCycle(date);cancelCopyMode()}};
  /** El día bajo el mouse solo importa en los modos de copia: fuera de ellos no se guarda (antes re-renderizaba toda la página en cada celda). */
  const hover=(date:string)=>{if(copyMode!=='NONE')setHoverDate(date);else if(hoverDate)setHoverDate('')};

  const startFill=(e:React.MouseEvent)=>{e.preventDefault();e.stopPropagation();const block=makeClipboard();if(!block)return;setFillBlock(block);setFillTargetId(selectionAnchorId||Array.from(selectedShiftIds)[0]||'');setFillDragging(true);setSelecting(false);setNotice('Rellenar: arrastre el handle azul hasta la última celda; el patrón se repetirá literalmente.')};
  const repeatFill=async(targetId:string,block:ClipboardBlock)=>{const target=coordByShift.get(targetId);if(!target)return;const startRow=block.originRow,startDay=block.originDay;const endRow=Math.max(startRow+block.rows-1,target.rowIndex),endDay=Math.max(startDay+block.cols-1,target.dayIndex);const pattern=new Map(block.cells.map(c=>[`${c.r}|${c.c}`,c]));const generated:ClipboardBlock={rows:endRow-startRow+1,cols:endDay-startDay+1,originRow:startRow,originDay:startDay,label:'Rellenar patrón',cells:[]};for(let r=0;r<generated.rows;r++)for(let c=0;c<generated.cols;c++){const p=pattern.get(`${r%block.rows}|${c%block.cols}`);if(p)generated.cells.push({...p,r,c})}const anchorShift=shiftByCoord.get(`${startRow}|${startDay}`);if(anchorShift)await applyBlockAt(anchorShift.id,generated,'Rellenar patrón')};

  const pasteExternalText=async(text:string)=>{if(!selectedShiftIds.size)return;const first=selectedSorted()[0];if(!first)return;const matrix=text.replace(/\r/g,'').split('\n').filter((_,i,a)=>i<a.length-1||a[i]!=='').map(r=>r.split('\t'));if(!matrix.length)return;const peopleByName=new Map(personnel.map(p=>[normalizeName(p.fullName),p]));const block:ClipboardBlock={rows:matrix.length,cols:Math.max(...matrix.map(r=>r.length)),originRow:0,originDay:0,label:'Excel',cells:[]};for(let r=0;r<block.rows;r++)for(let c=0;c<block.cols;c++){const raw=(matrix[r]?.[c]??'').trim();if(!raw){block.cells.push({r,c});continue}const p=peopleByName.get(normalizeName(raw))??personnel.find(x=>x.employeeId===raw);if(p)block.cells.push({r,c,employeeId:p.employeeId,employeeName:p.fullName});else{setError(`No pude resolver “${raw}” contra Personal disponible. Pega nombres completos o IDs de colaborador.`);return}}await applyBlockAt(first.id,block,'Pegar desde Excel')};

  const copyClass=(postId:string,date:string)=>{
    if(copyMode==='NONE')return '';
    const sourceDay=copyMode==='DAY_TARGET'&&date===copySourceDate;
    const targetDay=copyMode==='DAY_TARGET'&&hoverDate===date;
    const sourceCycle=copyMode==='CYCLE_TARGET'&&postId===copySourcePostId&&inDateRange(date,copySourceDate,copyCycleLength);
    const targetCycle=copyMode==='CYCLE_TARGET'&&postId===copySourcePostId&&hoverDate&&inDateRange(date,hoverDate,copyCycleLength);
    const candidateDay=copyMode==='DAY_SOURCE'&&hoverDate===date;
    return[sourceDay||sourceCycle?'copy-source':'',targetDay||targetCycle?'copy-target':'',candidateDay?'copy-candidate':''].filter(Boolean).join(' ');
  };
  const dayHeaderClass=(date:string)=>[
    date<today?'past-date':'',date===today?'today-date':'',
    copyMode==='DAY_SOURCE'&&hoverDate===date?'copy-candidate':'',
    copyMode==='DAY_TARGET'&&date===copySourceDate?'copy-source':'',
    copyMode==='DAY_TARGET'&&hoverDate===date?'copy-target':'',
    copyMode==='CYCLE_TARGET'&&inDateRange(date,copySourceDate,copyCycleLength)?'copy-source':'',
    copyMode==='CYCLE_TARGET'&&hoverDate&&inDateRange(date,hoverDate,copyCycleLength)?'copy-target':''
  ].filter(Boolean).join(' ');

  const reset=()=>{setSelectedShiftIds(new Set());setSelectionAnchorId('');setCopyMode('NONE')};

  // Listeners globales: se registran UNA vez y leen siempre la versión más reciente (antes se reinstalaban en cada cambio).
  const latest=useLatest({selectedShiftIds,clipboard,fillDragging,fillTargetId,fillBlock,copySelected,pasteSelected,undo,redo,deleteSelected,cancelCopyMode,pasteExternalText,repeatFill,setSelectedShiftIds});
  useEffect(()=>{
    const onMouseUp=()=>{
      setSelecting(false);
      const l=latest.current;
      if(l.fillDragging){const target=l.fillTargetId,block=l.fillBlock;setFillDragging(false);setFillTargetId('');setFillBlock(null);if(target&&block)void l.repeatFill(target,block)}
    };
    const onPaste=(e:ClipboardEvent)=>{const l=latest.current;if(isFormTarget(e.target)||!l.selectedShiftIds.size)return;const text=e.clipboardData?.getData('text/plain');if(!text)return;e.preventDefault();void l.pasteExternalText(text)};
    const onKey=(e:KeyboardEvent)=>{
      if(isFormTarget(e.target))return;const l=latest.current;const key=e.key.toLowerCase();const mod=e.ctrlKey||e.metaKey;
      if(e.key==='Escape'){l.cancelCopyMode();l.setSelectedShiftIds(new Set());return}
      if(mod&&key==='c'&&l.selectedShiftIds.size){e.preventDefault();l.copySelected(false)}
      else if(mod&&key==='v'&&l.clipboard&&l.selectedShiftIds.size){e.preventDefault();void l.pasteSelected()}
      else if(mod&&key==='z'&&!e.shiftKey){e.preventDefault();void l.undo()}
      else if((mod&&key==='y')||(mod&&e.shiftKey&&key==='z')){e.preventDefault();void l.redo()}
      else if((e.key==='Delete'||e.key==='Backspace')&&l.selectedShiftIds.size){e.preventDefault();void l.deleteSelected()}
    };
    window.addEventListener('mouseup',onMouseUp);document.addEventListener('paste',onPaste);window.addEventListener('keydown',onKey);
    return()=>{window.removeEventListener('mouseup',onMouseUp);document.removeEventListener('paste',onPaste);window.removeEventListener('keydown',onKey)};
  },[latest]);

  return{
    selectedShiftIds,clipboard,copyMode,history,redoStack,fillDragging,fillTargetId,hoverDate,
    selectionBounds,snapshotFor,beginCellSelection,dragSelectionAcross,copySelected,pasteSelected,startCopyDay,startCopyCycle,startCopySelection,
    cancelCopyMode,deleteSelected,undo,redo,onDayHeaderClick,hover,startFill,copyClass,dayHeaderClass,reset,
  };
}
