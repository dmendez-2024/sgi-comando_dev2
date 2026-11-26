import {AlertCircle, CircleCheck, Info, X} from 'lucide-react';
import './FeedbackNotice.css';

const icons = {error: AlertCircle, success: CircleCheck, info: Info};

export type FeedbackAction = {label: string; onClick: () => void};

type Props = {
  tone: keyof typeof icons;
  message: string;
  onDismiss?: () => void;
  action?: FeedbackAction;
};

export default function FeedbackNotice({tone, message, onDismiss, action}: Props) {
  const Icon = icons[tone];
  return <div className={`cj-feedback cj-feedback--${tone}`}>
    <span className="cj-feedback__message" role={tone === 'error' ? 'alert' : 'status'}>
      <Icon size={16} aria-hidden="true"/>
      <span>{message}</span>
    </span>
    {action && <button type="button" onClick={action.onClick}>{action.label}</button>}
    {onDismiss && <button type="button" aria-label="Cerrar aviso" onClick={onDismiss}><X size={16} aria-hidden="true"/></button>}
  </div>;
}
