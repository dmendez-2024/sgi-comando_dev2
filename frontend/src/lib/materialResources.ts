import {request} from '../api';
export type MaterialPost={postId:string;postCode:string;postName:string;pointId:string;pointName:string;companyId:string;companyName:string;clientId:string|null;clientName:string|null;fetchedAt:string|null};
export type MaterialItem=MaterialPost & {id:string;recordId:string;code:string;description:string;recordType:'IDENTIFIED'|'FUNGIBLE'|'LOTTED';quantity:number;serialNumber:string|null;lotCode:string|null;current:boolean;condition:string|null;observation:string|null;reportedAt:string|null;deliveryStatus:string|null};
export type MaterialMetrics={records:number;identified:number;fungible:number;lotted:number;novelties:number;unverified:number;withIssue:number;damaged:number;missing:number};
export type MaterialList={items:MaterialItem[];total:number;page:number;size:number;metrics:MaterialMetrics};
export type MaterialFilters={posts:MaterialPost[];totalPosts:number;consultedPosts:number};
export type MaterialReport={id:string;eventId:string;reportedAt:string;condition:string;previousCondition:string|null;observation:string|null;deliveryStatus:string;deliveryAttempts:string;lastError:string|null;reporterName:string;photoIds:string[]};
export type MaterialDetail={item:MaterialItem;reports:MaterialReport[];total:number;page:number;size:number};
export type MaterialQuery={type?:string;q?:string;condition?:string;companyId?:string;clientId?:string;pointId?:string;postId?:string};

/** Identificados: Control de Activos de SIC: RRMM (SGI_COM_SIC_RRMM_0004 y 0005), recortado al alcance del usuario. */
export type AssetCategoryGroup='ARMAMENT'|'COMMUNICATIONS'|'OTHER';
export type RrmmAsset=Omit<MaterialPost,'fetchedAt'> & {id:string;assetCode:string;productCode:string|null;productName:string|null;variantCode:string|null;variantName:string|null;serialNumber:string|null;
 status:string|null;unavailableReason:string|null;category:string|null;categoryGroup:AssetCategoryGroup;openAlerts:number;historical:boolean;
 lastMovementCode:string|null;lastMovementType:string|null;lastMovementStatus:string|null;lastMovementAt:string|null;
 condition:string|null;observation:string|null;reportedAt:string|null;conditionSource:'COMANDO'|'RRMM'|null};
export type AssetMetrics={total:number;armament:number;communications:number;other:number;withAlerts:number;withIssue:number;damaged:number;missing:number;available:number;assigned:number;inTransit:number;unavailable:number};
export type AssetList={items:RrmmAsset[];total:number;page:number;size:number;metrics:AssetMetrics;rrmmFetchedAt:string;rrmmTotal:number;unmatchedPositions?:number};
export type AssetQuery=MaterialQuery & {searchBy?:string;exact?:string;status?:string;attention?:string;includeHistorical?:string;refresh?:string};
export type AssetAlert={id:string;alertType:string|null;severity:string|null;sourceSystem:string|null;description:string|null;status:string|null;createdAt:string|null;resolvedAt:string|null;resolutionNote:string|null};
export type AssetMovement={id:string;code:string|null;movementType:string|null;status:string|null;occurredAt:string|null;movementReason:string|null;notes:string|null;origin:string|null;destination:string|null};
export type AssetDocumentFile={id:string;label:string|null;originalFilename:string|null;expiryDate:string|null;createdAt:string|null;active:boolean};
export type AssetDocument={id:string|null;code:string|null;name:string|null;description:string|null;documentType:string|null;requiresExpiryDate:boolean;files:AssetDocumentFile[]};
export type AssetOdometer={hasOdometer:boolean;initialOdometerKm:number|null;currentOdometerKm:number|null;odometerUpdatedAt:string|null;odometerSourceSystem:string|null;events:Record<string,unknown>[]};
export type AssetDetail={item:RrmmAsset;alerts:AssetAlert[];movements:AssetMovement[];documents:AssetDocument[];odometer:AssetOdometer;statusHistory:Record<string,unknown>[];reports:MaterialReport[];total:number;page:number;size:number};

const params=(filters:Record<string,string|undefined>,page:number,size:number)=>{const query=new URLSearchParams({page:String(page),size:String(size)});for(const [key,value] of Object.entries(filters))if(value)query.set(key,value);return query};
export const materialResources={
 filters:()=>request<MaterialFilters>('/api/material-resources/filters'),
 list:(filters:MaterialQuery,page:number,size:number)=>request<MaterialList>(`/api/material-resources?${params(filters,page,size)}`),
 detail:(id:string,page:number,size=20)=>request<MaterialDetail>(`/api/material-resources/items/${encodeURIComponent(id)}?page=${page}&size=${size}`),
 assets:(filters:AssetQuery,page:number,size:number)=>request<AssetList>(`/api/material-resources/assets?${params(filters,page,size)}`),
 asset:(id:string,page:number,size=20)=>request<AssetDetail>(`/api/material-resources/assets/${encodeURIComponent(id)}?page=${page}&size=${size}`),
};
export const MATERIAL_CONDITIONS:Record<string,string>={GOOD:'Conforme',WITH_ISSUE:'Con novedad',DAMAGED:'Dañado',MISSING:'No encontrado',REPLACED:'Reemplazado',NOT_VERIFIED:'No verificado'};
export const ASSET_STATUS:Record<string,string>={AVAILABLE:'Disponible',ASSIGNED:'Asignado',IN_TRANSIT:'En tránsito',UNAVAILABLE:'Indisponible'};
export const MOVEMENT_TYPES:Record<string,string>={ASSIGNMENT:'Asignación',WAREHOUSE_TRANSFER:'Traspaso entre bodegas',TRANSFER:'Traspaso',INBOUND:'Ingreso',OUTBOUND:'Egreso',RETURN:'Devolución',WRITE_OFF:'Baja'};
export const MOVEMENT_STATUS:Record<string,string>={CONFIRMED:'Confirmado',RECEIVED:'Recibido',PENDING:'Pendiente',CANCELLED:'Anulado',IN_TRANSIT:'En tránsito'};
export const ALERT_SOURCES:Record<string,string>={SGI_OPERATOR:'SGI: Operador',SIC_RRMM:'SIC: RRMM',SGI_COM:'SGI: Comando'};
export const DOCUMENT_TYPES:Record<string,string>={PERMIT:'Permiso'};
