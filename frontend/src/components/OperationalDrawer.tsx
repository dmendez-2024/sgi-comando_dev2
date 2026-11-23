import {useId,useRef,type ReactNode} from 'react';
import {X} from 'lucide-react';
import {useModal} from '../ui/useModal';

type OperationalDrawerProps={
  title:string;
  subtitle:string;
  onClose:()=>void;
  children:ReactNode;
  footer?:ReactNode;
  footerNote?:ReactNode;
  className?:string;
  bodyClassName?:string;
};

export function OperationalDrawer({title,subtitle,onClose,children,footer,footerNote,className='',bodyClassName=''}:OperationalDrawerProps){
  const titleId=useId();
  const dialogRef=useRef<HTMLElement>(null);
  const titleRef=useRef<HTMLHeadingElement>(null);
  useModal(dialogRef,titleRef,onClose);

  return <div className="nov-modal-backdrop operational-drawer-backdrop" onMouseDown={event=>{if(event.target===event.currentTarget)onClose()}}>
    <aside ref={dialogRef} className={`nov-modal operational-drawer ${className}`} role="dialog" aria-modal="true" aria-labelledby={titleId}>
      <header><div><h3 ref={titleRef} id={titleId} tabIndex={-1}>{title}</h3><span>{subtitle}</span></div><button type="button" aria-label="Cerrar detalle" onClick={onClose}><X size={19}/></button></header>
      <div className={`nov-modal-body ${bodyClassName}`}>{children}</div>
      {footer&&<footer>{footer}</footer>}
      {footerNote}
    </aside>
  </div>
}
