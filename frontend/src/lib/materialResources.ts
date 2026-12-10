import {request} from '../api';
export type MaterialPost={postId:string;postCode:string;postName:string;pointId:string;pointName:string;companyId:string;companyName:string;clientId:string|null;clientName:string|null;fetchedAt:string|null};
export type MaterialItem=MaterialPost & {id:string;recordId:string;code:string;description:string;recordType:'IDENTIFIED'|'FUNGIBLE'|'LOTTED';quantity:number;serialNumber:string|null;lotCode:string|null;current:boolean;condition:string|null;observation:string|null;reportedAt:string|null;deliveryStatus:string|null};
export type MaterialMetrics={records:number;identified:number;fungible:number;lotted:number;novelties:number;unverified:number};
export type MaterialList={items:MaterialItem[];total:number;page:number;size:number;metrics:MaterialMetrics};
export type MaterialFilters={posts:MaterialPost[];totalPosts:number;consultedPosts:number};
export type MaterialReport={id:string;eventId:string;reportedAt:string;condition:string;previousCondition:string|null;observation:string|null;deliveryStatus:string;deliveryAttempts:string;lastError:string|null;reporterName:string;photoIds:string[]};
export type MaterialDetail={item:MaterialItem;reports:MaterialReport[];total:number;page:number;size:number};
export type MaterialQuery={type?:string;q?:string;condition?:string;companyId?:string;clientId?:string;pointId?:string;postId?:string};
export const materialResources={
 filters:()=>request<MaterialFilters>('/api/material-resources/filters'),
 list:(filters:MaterialQuery,page:number,size:number)=>{const query=new URLSearchParams({page:String(page),size:String(size)});for(const [key,value] of Object.entries(filters))if(value)query.set(key,value);return request<MaterialList>(`/api/material-resources?${query}`)},
 detail:(id:string,page:number,size=20)=>request<MaterialDetail>(`/api/material-resources/items/${encodeURIComponent(id)}?page=${page}&size=${size}`),
};
export const MATERIAL_CONDITIONS:Record<string,string>={GOOD:'Conforme',WITH_ISSUE:'Con novedad',DAMAGED:'Dañado',MISSING:'No encontrado',REPLACED:'Reemplazado',NOT_VERIFIED:'No verificado'};
