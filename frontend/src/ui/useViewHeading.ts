import {useEffect,useRef} from 'react';

/** Las vistas internas de un módulo también deben comenzar por su título. */
export function useViewHeading(view:string){
  const previous=useRef(view);
  useEffect(()=>{
    if(previous.current===view)return;
    previous.current=view;
    const frame=requestAnimationFrame(()=>{
      const title=document.querySelector<HTMLElement>('#contenido h1,#contenido h2');
      if(!title)return;
      title.tabIndex=-1;
      title.focus({preventScroll:true});
      // Mostrar también la barra con las migas; enfocar solo el h2 la dejaba fuera de vista.
      (document.querySelector('.app-header')??title).scrollIntoView({block:'start'});
    });
    return()=>cancelAnimationFrame(frame);
  },[view]);
}
