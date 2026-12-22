import {ClipboardList, DoorOpen} from 'lucide-react';
import {formatDateTime} from '../lib/format';
import {RecordCard, RecordCardFields, RecordCardTimeline} from '../ui/RecordCard';

/** Campos que el Agente llenó en el ingreso o en la salida: nombre a la izquierda y valor a la derecha. */
export function LogbookFields({title,fields}:{title:string;fields:{fieldId:string;name:string;value:string}[]}){
  return <RecordCard icon={ClipboardList} title={title} count={`${fields.length} ${fields.length===1?'campo':'campos'}`}>
    <RecordCardFields items={fields.map(field=>({id:field.fieldId,label:field.name,value:field.value||'—'}))}/>
  </RecordCard>;
}

/** Ingreso y salida del registro, del más reciente al más antiguo. */
export function LogbookMovements({events}:{events:{id:string;at:string;title:string;place:string}[]}){
  return <RecordCardTimeline icon={DoorOpen} title="Ingreso y salida"
    items={events.map(event=>({id:event.id,meta:formatDateTime(event.at),title:event.title,detail:event.place}))}/>;
}
