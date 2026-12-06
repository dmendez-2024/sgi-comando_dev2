import { useEffect, useRef, useState } from 'react';
import { request } from '../api';

const root = '/api/communication/received';
type Item = {id: string; sender: string};
type Message = {id: string; direction: string; text: string; sentAt: string};
type History = {items: Message[]; nextBefore?: string};

function ReceivedChat({ item }: {item: Item}) {
  const path = root + '/' + item.id + '/messages';
  const [messages, setMessages] = useState<Message[]>([]);
  const [before, setBefore] = useState<string>();
  const [text, setText] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const pending = useRef(false);
  const key = useRef('');
  function merge(items: Message[]) {
    setMessages(old => [...new Map([...old,...items].map(m => [m.id,m])).values()].sort((a,b) => a.sentAt.localeCompare(b.sentAt) || a.id.localeCompare(b.id)));
  }
  useEffect(() => {
    let active = true, loading = false, first = true;
    async function refresh() {
      if (loading || document.hidden) return;
      loading = true;
      try {
        const page = await request<History>(path);
        if (active) { merge(page.items); if (first) setBefore(page.nextBefore); first = false; }
      } catch { if (active) setError('No se pudo cargar la conversación.'); }
      finally { loading = false; }
    }
    void refresh(); const timer = setInterval(refresh, 15000);
    return () => { active = false; clearInterval(timer); };
  }, [path]);
  async function submit(send: boolean) {
    if (pending.current) return;
    pending.current = true; setBusy(true); setError('');
    try {
      if (send) {
        key.current ||= crypto.randomUUID();
        merge([await request<Message>(path, {method:'POST', headers:{'Idempotency-Key':key.current},
          body:JSON.stringify({clientRequestId:key.current,text:text.trim()})})]);
        key.current = ''; setText('');
      } else {
        const page = await request<History>(path + '?before=' + encodeURIComponent(before!));
        merge(page.items); setBefore(page.nextBefore);
      }
    } catch { setError('No se completó la operación. Puedes reintentar.'); }
    finally { pending.current = false; setBusy(false); }
  }
  return <><h3>{item.sender}</h3>{before && <button disabled={busy} onClick={() => void submit(false)}>Mensajes anteriores</button>}
    <div style={{maxHeight:'45dvh',overflow:'auto',overflowWrap:'anywhere'}}>{messages.map(m => <p key={m.id}><b>{m.direction === 'IN' ? 'Tú' : item.sender}</b><br/>{m.text}</p>)}</div>
    {error && <p role="alert">{error}</p>}
    <textarea aria-label="Respuesta" maxLength={500} disabled={busy} value={text} onChange={e => {setText(e.target.value); key.current='';}}/>
    <button disabled={busy || !text.trim()} onClick={() => void submit(true)}>Responder</button></>;
}

export default function ReceivedPointChats() {
  const dialog = useRef<HTMLDialogElement>(null);
  const [open,setOpen] = useState(false);
  const [items,setItems] = useState<Item[]>([]);
  const [selected,select] = useState<Item>();
  const [error,setError] = useState('');
  useEffect(() => {
    if (!open) return;
    dialog.current?.showModal();
    let active = true;
    const refresh = () => { if (!document.hidden) request<Item[]>(root).then(data => {if(active){setItems(data);setError('');}})
      .catch(() => {if(active)setError('No se pudo consultar la bandeja.');}); };
    refresh(); const timer=setInterval(refresh,15000);
    return () => {active=false;clearInterval(timer);};
  },[open]);
  const close=()=>{setOpen(false);select(undefined);};
  return <><button onClick={()=>setOpen(true)}>Mensajes recibidos</button>{open && <dialog ref={dialog} aria-label="Mensajes recibidos" onCancel={close}>
    <button onClick={close}>Cerrar</button>
    {selected ? <><button onClick={()=>select(undefined)}>Volver a recibidos</button><ReceivedChat key={selected.id} item={selected}/></> :
      <><h2>Mensajes recibidos</h2>{error || (!items.length && 'Sin conversaciones.')}
        {items.map(i=><p key={i.id}><button onClick={()=>select(i)}>{i.sender}</button></p>)}</>}
    </dialog>}</>;
}
