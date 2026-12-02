import {useContext,type AnchorHTMLAttributes} from 'react';
import {NavigationContext} from './navigationContext';
import {routeHref} from './routes';

type Props=Omit<AnchorHTMLAttributes<HTMLAnchorElement>,'href'|'onClick'>&{page:string;onNavigate?:(name:string)=>void};
export function NavLink({page,onNavigate,children,...props}:Props){
  const navigation=useContext(NavigationContext);
  return <a {...props} href={routeHref(page,import.meta.env.BASE_URL)} onClick={event=>{
    if(event.defaultPrevented||event.button!==0||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey||event.currentTarget.target&&event.currentTarget.target!=='_self')return;
    if(!onNavigate&&!navigation)return;
    event.preventDefault();
    if(onNavigate)onNavigate(page);else void navigation?.navigate(page);
  }}>{children}</a>;
}
