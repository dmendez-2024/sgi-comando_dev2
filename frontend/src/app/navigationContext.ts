import {createContext} from 'react';
import type {RouteContext} from './routes';

export type NavigationOptions={replace?:boolean;force?:boolean};
export type Navigation={
  navigate:(name:string,context?:RouteContext,options?:NavigationOptions)=>Promise<boolean>;
  registerBlocker:(blocker:()=>Promise<boolean>)=>()=>void;
};
export const NavigationContext=createContext<Navigation|null>(null);
