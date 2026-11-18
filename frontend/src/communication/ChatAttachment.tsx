import { useEffect, useState } from 'react';
import { ImageOff, Paperclip } from 'lucide-react';
import { ImageCarousel } from '../components/ImageCarousel';
import { communicationApi as api, communicationError, type Attachment } from './communicationApi';

export default function ChatAttachment({ attachment, onDownload }: { attachment: Attachment; onDownload: (attachment: Attachment) => void }) {
  const isImage = attachment.kind === 'IMAGE' || attachment.contentType.startsWith('image/');
  const [url, setUrl] = useState('');
  const [error, setError] = useState('');
  const [retry, setRetry] = useState(0);
  const [open, setOpen] = useState(false);

  useEffect(() => {
    if (!isImage) return;
    let active = true;
    let objectUrl = '';
    setUrl('');
    setError('');
    setOpen(false);
    void api.content(attachment.attachmentId).then(blob => {
      if (!active) return;
      objectUrl = URL.createObjectURL(blob);
      setUrl(objectUrl);
    }).catch(reason => { if (active) setError(communicationError(reason)); });
    return () => {
      active = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [attachment.attachmentId, isImage, retry]);

  if (!isImage) return <button type="button" className="comm-button" onClick={() => onDownload(attachment)}><Paperclip size={14} />{attachment.originalName}</button>;

  return <div className="comm-chat-photo">
    {url && !error ? <button type="button" className="comm-photo-preview" aria-label={`Ver imagen ${attachment.originalName}`} aria-haspopup="dialog" onClick={() => setOpen(true)}>
      <img src={url} alt={attachment.originalName} onError={() => setError('No se pudo mostrar esta imagen.')} />
      <span>{attachment.originalName}<small>Ver imagen</small></span>
    </button> : error ? <div className="comm-photo-error">
      <ImageOff size={22} aria-hidden="true" /><span role="alert">{error}</span>
      <button type="button" className="comm-button" onClick={() => setRetry(value => value + 1)}>Reintentar</button>
      <button type="button" className="comm-button" onClick={() => onDownload(attachment)}>Descargar {attachment.originalName}</button>
    </div> : <div className="comm-photo-loading" role="status">Cargando imagen…</div>}
    {open && url && <ImageCarousel images={[{ id: attachment.attachmentId, src: url, label: attachment.originalName, mime: attachment.contentType }]} index={0} onIndexChange={() => {}} onClose={() => setOpen(false)} title="Imagen de la conversación" />}
  </div>;
}
