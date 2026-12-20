import {useEffect,useId,useLayoutEffect,useRef,useState,type CSSProperties,type KeyboardEvent,type RefObject} from 'react';
import {createPortal} from 'react-dom';
import {ChevronDown,type LucideIcon} from 'lucide-react';
import {NavLink} from '../app/NavLink';
import {DISABLED_PAGES} from '../app/routes';
import '../ui/SidebarPopup.css';

export type NavItem={name:string;icon:LucideIcon;children?:NavItem[]};
export type NavGroup={name:string;icon:LucideIcon;children:NavItem[]};
type Props={group:NavGroup;active:string;onChange:(value:string)=>void;compact:boolean};

export function SidebarGroup({group,active,onChange,compact}:Props){
  const contains=group.children.some(item=>item.name===active||item.children?.some(child=>child.name===active));
  const [expanded,setExpanded]=useState(group.name==='Operaciones'||contains);
  const [nestedExpanded,setNestedExpanded]=useState(contains);
  const [popup,setPopup]=useState(false);
  const trigger=useRef<HTMLButtonElement>(null);
  const menuId=useId();
  useEffect(()=>{if(contains)setExpanded(true)},[contains]);
  useEffect(()=>{if(contains)setNestedExpanded(true)},[contains]);
  useEffect(()=>{setPopup(false)},[compact,active]);
  const Icon=group.icon;
  const open=compact?popup:expanded;
  return <div className={`navgroup ${open?'open':''}`}>
    <button ref={trigger} type="button" title={group.name} aria-label={group.name}
      className={`groupbutton ${contains?'group-active':''} ${compact&&contains?'active':''}`} aria-expanded={open}
      aria-controls={open?menuId:undefined} aria-haspopup={compact?'menu':undefined}
      onClick={()=>compact?setPopup(value=>!value):setExpanded(value=>!value)}
      onKeyDown={event=>{if(compact&&['ArrowDown','ArrowUp'].includes(event.key)){event.preventDefault();setPopup(true)}}}>
      <Icon size={20} aria-hidden="true"/><span>{group.name}</span><ChevronDown className="chevron" size={16} aria-hidden="true"/>
    </button>
    {!compact&&expanded&&<div className="submenu" id={menuId}>{group.children.map(({name,icon:ItemIcon,children})=><div key={name}>
      {children?<><button type="button" className={`cj-nested-toggle ${children.some(child=>child.name===active)?'group-active':''}`} aria-expanded={nestedExpanded} onClick={()=>setNestedExpanded(value=>!value)}><ItemIcon size={20} aria-hidden="true"/><span>{name}</span><ChevronDown size={16} className="chevron" aria-hidden="true"/></button>
        {nestedExpanded&&<div className="cj-nested-children">{children.map(child=><NavLink key={child.name} page={child.name} title={child.name} aria-current={active===child.name?'page':undefined} className={active===child.name?'active':''} onNavigate={onChange}><child.icon size={20} aria-hidden="true"/><span>{child.name}</span></NavLink>)}</div>}</>
      :DISABLED_PAGES.has(name)?<a className="cj-nav-disabled" aria-disabled="true" title={name} aria-label={name}>
        <ItemIcon size={20} aria-hidden="true"/><span>{name}</span>
      </a>:<NavLink page={name} title={name} aria-label={name} aria-current={active===name?'page':undefined} className={active===name?'active':''} onNavigate={onChange}>
        <ItemIcon size={20} aria-hidden="true"/><span>{name}</span>
      </NavLink>}</div>)}</div>}
    {compact&&popup&&<GroupPopup id={menuId} group={group} active={active} trigger={trigger} onClose={()=>setPopup(false)} onChange={name=>{setPopup(false);onChange(name)}}/>}
  </div>;
}

function GroupPopup({id,group,active,trigger,onClose,onChange}:{id:string;group:NavGroup;active:string;trigger:RefObject<HTMLButtonElement|null>;onClose:()=>void;onChange:(value:string)=>void}){
  const menu=useRef<HTMLDivElement>(null);
  const closeRef=useRef(onClose);
  closeRef.current=onClose;
  const [anchor,setAnchor]=useState<{left:number;top:number}|null>(null);
  useLayoutEffect(()=>{
    const place=()=>{
      const rect=trigger.current?.getBoundingClientRect();
      if(!rect||rect.bottom<=0||rect.top>=window.innerHeight){closeRef.current();return}
      const gutter=16;
      const width=menu.current?.offsetWidth??248,height=menu.current?.offsetHeight??0;
      setAnchor({left:Math.max(gutter,Math.min(rect.right+gutter,window.innerWidth-width-gutter)),top:Math.max(gutter,Math.min(rect.top,window.innerHeight-height-gutter))});
    };
    place();
    window.addEventListener('resize',place);
    window.addEventListener('scroll',place,true);
    return()=>{window.removeEventListener('resize',place);window.removeEventListener('scroll',place,true)};
  },[trigger]);
  const placed=Boolean(anchor);
  useEffect(()=>{
    if(!placed)return;
    (menu.current?.querySelector<HTMLElement>('[aria-current="page"]')??menu.current?.querySelector<HTMLElement>('[role="menuitem"]'))?.focus();
    const outside=(event:PointerEvent)=>{if(!menu.current?.contains(event.target as Node)&&!trigger.current?.contains(event.target as Node))closeRef.current()};
    document.addEventListener('pointerdown',outside);
    return()=>{
      document.removeEventListener('pointerdown',outside);
      if(document.activeElement===document.body&&trigger.current?.isConnected)trigger.current.focus({preventScroll:true});
    };
  },[placed,trigger]);
  const keys=(event:KeyboardEvent)=>{
    const items=[...menu.current?.querySelectorAll<HTMLElement>('[role="menuitem"]')??[]];
    const index=items.indexOf(document.activeElement as HTMLElement);
    if(event.key==='Escape'){
      event.preventDefault();event.stopPropagation();onClose();trigger.current?.focus();
    }else if(event.key==='Tab'){
      event.preventDefault();
      const buttons=[...trigger.current?.closest('aside')?.querySelectorAll<HTMLElement>('button:not(:disabled),a[href]')??[]].filter(button=>button.getClientRects().length>0);
      const next=buttons[buttons.indexOf(trigger.current!)+(event.shiftKey?-1:1)];
      onClose();(next??trigger.current)?.focus();
    }else if(event.key===' '){event.preventDefault();items[index]?.click();}
    else if(['ArrowDown','ArrowUp','Home','End'].includes(event.key)){
      event.preventDefault();
      const next=event.key==='Home'?0:event.key==='End'?items.length-1:(index+(event.key==='ArrowDown'?1:-1)+items.length)%items.length;
      items[next]?.focus();
    }
  };
  const style=anchor?{'--sidebar-group-left':`${anchor.left}px`,'--sidebar-group-top':`${anchor.top}px`} as CSSProperties:undefined;
  return createPortal(<div ref={menu} id={id} role="menu" aria-label={group.name} className="cj-sidebar-popup" data-placed={placed} style={style} onKeyDown={keys}
    onBlur={event=>{if(event.relatedTarget&&!event.currentTarget.contains(event.relatedTarget)&&event.relatedTarget!==trigger.current)onClose()}}>
    <div className="cj-sidebar-popup__title" aria-hidden="true">{group.name}</div>
    {group.children.map(({name,icon:Icon,children})=><div key={name}>{children?<><div className="cj-submenu-section">{name}</div>{children.map(child=><NavLink key={child.name} page={child.name} role="menuitem" tabIndex={-1} aria-current={active===child.name?'page':undefined} onNavigate={onChange}><child.icon size={20} aria-hidden="true"/><span>{child.name}</span></NavLink>)}</>
    :DISABLED_PAGES.has(name)?<a className="cj-nav-disabled" role="menuitem" aria-disabled="true" tabIndex={-1}>
      <Icon size={20} aria-hidden="true"/><span>{name}</span>
    </a>:<NavLink page={name} role="menuitem" tabIndex={-1} aria-current={active===name?'page':undefined} onNavigate={onChange}>
      <Icon size={20} aria-hidden="true"/><span>{name}</span>
    </NavLink>}</div>)}
  </div>,document.getElementById('cj-layers')??document.body);
}
