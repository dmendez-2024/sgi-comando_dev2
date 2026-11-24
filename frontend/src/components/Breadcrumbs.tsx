import {ChevronRight} from 'lucide-react';
import {NavLink} from '../app/NavLink';
import {useBreadcrumbItems,type BreadcrumbItem} from '../app/breadcrumbs';
import '../ui/Breadcrumbs.css';

export default function Breadcrumbs({page,title,home}:{page:string;title:string;home:string}){
  const detail=useBreadcrumbItems();
  const items:readonly BreadcrumbItem[]=detail.length
    ?[{label:'Inicio',page:home},...detail]
    :page===home?[{label:page==='Dashboard'?'Inicio':title}]:[{label:'Inicio',page:home},{label:title}];
  return <nav className="cj-breadcrumbs" aria-label="Migas de pan"><ol>
    {items.map((item,index)=>{
      const current=index===items.length-1;
      return <li key={`${index}:${item.label}`}>
        {index>0&&<ChevronRight aria-hidden="true" focusable="false"/>}
        {current?<span aria-current="page">{item.label}</span>
          :item.disabled?<span aria-disabled="true">{item.label}</span>
          :item.page?<NavLink page={item.page} onNavigate={item.onSelect?()=>item.onSelect?.():undefined}>{item.label}</NavLink>
          :item.onSelect?<button type="button" onClick={item.onSelect}>{item.label}</button>
          :<span>{item.label}</span>}
      </li>;
    })}
  </ol></nav>;
}
