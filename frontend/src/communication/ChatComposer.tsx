import { useRef } from 'react';
import { LoaderCircle, Paperclip, Send, X } from 'lucide-react';
import { AutoGrowTextarea } from '../ui/AutoGrowTextarea';
import { HiddenFileInput } from '../ui/HiddenFileInput';

type Props = {
  text: string;
  files: File[];
  maxLength: number;
  accept: string;
  disabled: boolean;
  sending: boolean;
  canSend: boolean;
  closed: boolean;
  onTextChange: (value: string) => void;
  onFiles: (files: File[]) => void;
  onRemove: (index: number) => void;
  onSend: () => void;
};

export default function ChatComposer({ text, files, maxLength, accept, disabled, sending, canSend, closed, onTextChange, onFiles, onRemove, onSend }: Props) {
  const picker = useRef<HTMLInputElement>(null);

  return <div className="comm-chat-composer">
    {files.length > 0 && <div className="comm-composer-files" aria-label="Archivos por enviar">{files.map((file, index) => <div className="comm-composer-file" key={index}>
      <Paperclip size={14} aria-hidden="true" /><span title={file.name}>{file.name}</span>
      <button type="button" disabled={disabled} aria-label={`Quitar ${file.name}`} onClick={() => onRemove(index)}><X size={14} /></button>
    </div>)}</div>}
    <div className="comm-composer-row">
      <div className="comm-composer-field">
        <button type="button" className="comm-composer-attach" aria-label="Adjuntar fotos o archivos" title="Adjuntar fotos o archivos" disabled={disabled} onClick={() => picker.current?.click()}><Paperclip size={22} /></button>
        <HiddenFileInput ref={picker} multiple accept={accept} disabled={disabled} onChange={event => { onFiles(Array.from(event.target.files || [])); event.target.value = ''; }} />
        <AutoGrowTextarea maxHeight={132} aria-label="Mensaje en conversación" placeholder={closed ? 'Escriba para reabrir la conversación…' : 'Escriba un mensaje'} disabled={disabled} maxLength={maxLength} value={text} onChange={event => onTextChange(event.target.value)} onKeyDown={event => {
          if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
            event.preventDefault();
            if (canSend) onSend();
          }
        }} />
        {text.length >= maxLength * .8 && <small className="comm-composer-count">{text.length}/{maxLength}</small>}
      </div>
      <button type="button" className="comm-composer-send" aria-label={sending ? 'Enviando mensaje' : 'Enviar mensaje'} title="Enviar mensaje (Enter)" disabled={!canSend} onClick={onSend}>{sending ? <LoaderCircle className="comm-send-spinner" size={22} /> : <Send size={22} />}</button>
    </div>
  </div>;
}
