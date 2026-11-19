import {ClipboardCopy,ClipboardPaste,Copy,Trash2,X} from 'lucide-react';
import type {CopyMode,Personnel} from '../types';
import EmployeeAvatar from './EmployeeAvatar';

type Props={
  barRef:React.RefObject<HTMLDivElement|null>;
  selectedPerson?:Personnel;evaluating:boolean;onClearPerson:()=>void;
  showTools:boolean;selectedCount:number;hasClipboard:boolean;canUndo:boolean;canRedo:boolean;copyMode:CopyMode;
  onCopy:()=>void;onPaste:()=>void;onCopyDay:()=>void;onCopyCycle:()=>void;onCopySelection:()=>void;onClear:()=>void;onUndo:()=>void;onRedo:()=>void;onCancelCopy:()=>void;
};

/** Persona seleccionada (con su leyenda de colores) y barra de herramientas tipo Excel del Borrador. */
export default function MatrixTopBar(p:Props){
  if(!p.selectedPerson&&!p.showTools)return null;
  return <div className="assignments-main-top" ref={p.barRef}>
    <div className="main-top-row">
      {p.selectedPerson&&<div className="selection-banner inline-selection-banner"><EmployeeAvatar employeeId={p.selectedPerson.employeeId} photoKey={p.selectedPerson.photoKey}/><div><strong>{p.selectedPerson.fullName}</strong><span>{p.evaluating?'Evaluando timeline…':'Verde: cumple · Amarillo: alerta · Rojo: bloqueo'}</span></div><button onClick={p.onClearPerson}><X size={14}/>Limpiar persona</button></div>}
      {p.showTools&&<div className="excel-toolbar spreadsheet-toolbar inline-excel-toolbar">
        <span className="selection-count">{p.selectedCount?`${p.selectedCount} celdas seleccionadas`:'Selecciona celdas directamente · Shift/Ctrl habilitados'}</span>
        <button disabled={!p.selectedCount} onClick={p.onCopy}><ClipboardCopy size={15}/>Copiar</button>
        <button disabled={!p.selectedCount||!p.hasClipboard} onClick={p.onPaste}><ClipboardPaste size={15}/>Pegar</button>
        <div className="copy-units"><button onClick={p.onCopyDay}><Copy size={15}/>Copiar día</button><button disabled={!p.selectedCount} onClick={p.onCopyCycle}><Copy size={15}/>Copiar ciclo</button><button disabled={!p.selectedCount} onClick={p.onCopySelection}><Copy size={15}/>Copiar selección</button></div>
        <button disabled={!p.selectedCount} className="danger-light" onClick={p.onClear}><Trash2 size={15}/>Vaciar</button>
        <button disabled={!p.canUndo} onClick={p.onUndo}>↶ Deshacer</button><button disabled={!p.canRedo} onClick={p.onRedo}>↷ Rehacer</button>
        {p.copyMode!=='NONE'&&<button className="cancel-copy" onClick={p.onCancelCopy}><X size={14}/>Cancelar {p.copyMode.startsWith('CYCLE')?'ciclo':p.copyMode.startsWith('DAY')?'día':'selección'}</button>}
      </div>}
    </div>
  </div>;
}
