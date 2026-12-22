import {ClipboardList, DoorOpen} from 'lucide-react';
import {formatDateTime} from '../lib/format';
import {RecordCard, RecordCardTimeline} from '../ui/RecordCard';
import './LogbookRecordDetail.css';

/** Campos que el Agente llenó en el ingreso o en la salida: nombre a la izquierda y valor a la derecha. */
export function LogbookFields({title,fields}:{title:string;fields:{fieldId:string;name:string;value:string}[]}){
  return <RecordCard icon={ClipboardList} title={title} count={`${fields.length} ${fields.length===1?'campo':'campos'}`}>
    <dl className="cj-logbook-fields">
      {fields.map(field=><div key={field.fieldId}><dt>{field.name}</dt><dd>{field.value||'—'}</dd></div>)}
    </dl>
  </RecordCard>;
}

/** Ingreso y salida del registro, del más reciente al más antiguo. */
export function LogbookMovements({events}:{events:{id:string;at:string;title:string;place:string}[]}){
  return <RecordCardTimeline icon={DoorOpen} title="Ingreso y salida"
    items={events.map(event=>({id:event.id,meta:formatDateTime(event.at),title:event.title,detail:event.place}))}/>;
}
