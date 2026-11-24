import {createElement,useRef,type HTMLAttributes} from 'react';
import {useModal} from './useModal';

type Props=HTMLAttributes<HTMLElement>&{
  as?:'div'|'section'|'aside';
  label?:string;
  onClose:()=>void;
};

/** Conserva la superficie existente y comparte foco, Escape, aislamiento y retorno. */
export function DialogSurface({as='div',label,onClose,children,...props}:Props){
  const ref=useRef<HTMLElement>(null);
  useModal(ref,ref,onClose);
  return createElement(as,{...props,ref,role:'dialog','aria-modal':true,'aria-label':label,tabIndex:-1},children);
}
