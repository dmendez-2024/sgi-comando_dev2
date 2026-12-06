/**
 * Mapas territoriales (CAJ-STD-UI-001 §11, regla 8): los SVG de mapas viven en `ui/`;
 * las páginas (Territorio y Dashboard) solo pasan datos. El color de cada Zona sale de la
 * paleta categórica `--cj-viz-*` (color por entidad, nunca por posición).
 */
import {useMemo} from 'react';
import {Map as MapIcon} from 'lucide-react';

export type MapPoint=[number,number];
type MapShape=MapPoint[]|MapPoint[][];
type GeoGeometry={type:'Polygon'|'MultiPolygon';coordinates:MapPoint[][]|MapPoint[][][]};
export type GeoFeature={id:string;type:'Feature';properties:{code:string;officialCode?:string;name:string;type?:string;typeLabel?:string;labelPoint?:MapPoint};geometry:GeoGeometry};
export type TerritoryGeoJson={type:'FeatureCollection';countryName:string;countryCode?:string;countryIsoAlpha3?:string;datasetVersion:string;detail?:string;total:number;subdivisionType?:string;subdivisionSingular?:string;subdivisionPlural?:string;features:GeoFeature[]};

/** Estructura mínima de Zonas, Regiones y provincias que el mapa operacional necesita. */
export type MapZone={id:string;code:string;name:string;status:string};
export type MapRegion={id:string;zoneId:string;name:string;status:string};
export type MapProvince={id:string;code:string;name:string;zoneId?:string;regionId?:string};
export type MapTree={zones:MapZone[];regions:MapRegion[];provinces:MapProvince[]};

const ZONE_COLORS=['var(--cj-viz-1)','var(--cj-viz-2)','var(--cj-viz-7)','var(--cj-viz-3)','var(--cj-viz-8)','var(--cj-viz-4)','var(--cj-viz-5)','var(--cj-viz-6)'];
const FIXED_ZONE_COLORS:Record<string,string>={ZN:'var(--cj-viz-4)',ZS:'var(--cj-viz-6)'};
/** Redondeo de coordenadas del trazado SVG (no es formato de presentación). */
function round(value:number,digits:number){const factor=10**digits;return Math.round(value*factor)/factor}

function zoneColor(zone:MapZone){
  if(FIXED_ZONE_COLORS[zone.code])return FIXED_ZONE_COLORS[zone.code];
  let hash=0;for(const char of zone.code||zone.id)hash=((hash<<5)-hash+char.charCodeAt(0))|0;
  return ZONE_COLORS[Math.abs(hash)%ZONE_COLORS.length];
}
function geoRings(feature:GeoFeature):MapPoint[][]{
  return feature.geometry.type==='Polygon'
    ? feature.geometry.coordinates as MapPoint[][]
    : (feature.geometry.coordinates as MapPoint[][][]).flat();
}

type MapBounds={minX:number;maxX:number;minY:number;maxY:number};
type MapFrame={x:number;y:number;width:number;height:number};
function geometryMapShape(raw?:string):MapShape|null{
  if(!raw)return null;
  try{
    let geometry=JSON.parse(raw);
    if(geometry?.type==='Feature')geometry=geometry.geometry;
    if(geometry?.type==='Polygon'&&Array.isArray(geometry.coordinates))return geometry.coordinates as MapPoint[][];
    if(geometry?.type==='MultiPolygon'&&Array.isArray(geometry.coordinates))return geometry.coordinates.flat(1) as MapPoint[][];
  }catch{}
  return null;
}
function shapeRings(shape:MapShape):MapPoint[][]{return typeof shape[0]?.[0]==='number'?[shape as MapPoint[]]:shape as MapPoint[][]}
function shapeBounds(shapes:MapShape[]):MapBounds|null{
  const points=shapes.flatMap(shape=>shapeRings(shape).flat());
  if(!points.length)return null;
  return{minX:Math.min(...points.map(p=>p[0])),maxX:Math.max(...points.map(p=>p[0])),minY:Math.min(...points.map(p=>p[1])),maxY:Math.max(...points.map(p=>p[1]))};
}
function projectDynamicPoint([x,y]:MapPoint,bounds:MapBounds,frame:MapFrame):MapPoint{
  const spanX=Math.max(bounds.maxX-bounds.minX,.001),spanY=Math.max(bounds.maxY-bounds.minY,.001);
  const scale=Math.min(frame.width/spanX,frame.height/spanY);
  return[
    frame.x+(frame.width-spanX*scale)/2+(x-bounds.minX)*scale,
    frame.y+(frame.height-spanY*scale)/2+(bounds.maxY-y)*scale
  ];
}
function dynamicMapPath(shape:MapShape,bounds:MapBounds,frame:MapFrame){
  return shapeRings(shape).map(ring=>ring.map((point,index)=>{const [x,y]=projectDynamicPoint(point,bounds,frame);return`${index?'L':'M'}${round(x,1)} ${round(y,1)}`}).join(' ')+' Z').join(' ');
}
function projector(features:GeoFeature[],frame:{x:number;y:number;width:number;height:number}){
  const points=features.flatMap(feature=>geoRings(feature).flat());
  if(!points.length)return null;
  const longitudes=points.map(point=>point[0]);const latitudes=points.map(point=>point[1]);
  const minLon=Math.min(...longitudes),maxLon=Math.max(...longitudes),minLat=Math.min(...latitudes),maxLat=Math.max(...latitudes);
  const spanLon=Math.max(maxLon-minLon,.001),spanLat=Math.max(maxLat-minLat,.001);
  const scale=Math.min(frame.width/spanLon,frame.height/spanLat);
  const offsetX=frame.x+(frame.width-spanLon*scale)/2;
  const offsetY=frame.y+(frame.height-spanLat*scale)/2;
  return ([longitude,latitude]:MapPoint):MapPoint=>[offsetX+(longitude-minLon)*scale,offsetY+(maxLat-latitude)*scale];
}
function geoPath(feature:GeoFeature,project:(point:MapPoint)=>MapPoint){
  return geoRings(feature).map(ring=>ring.map((point,index)=>{const [x,y]=project(point);return `${index?'L':'M'}${round(x,2)} ${round(y,2)}`}).join(' ')+' Z').join(' ');
}
function geoKey(value:string){return (value||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').trim().toLowerCase()}

export function TerritoryOperationalMap({tree,geo,error}:{tree:MapTree;geo:TerritoryGeoJson|null;error:string}){
  const assignments=useMemo(()=>{
    const zones=new Map(tree.zones.map(zone=>[zone.id,zone]));
    const regions=new Map(tree.regions.map(region=>[region.id,region]));
    const provincesByCode=new Map(tree.provinces.map(province=>[geoKey(province.code),province]));
    const provincesByName=new Map(tree.provinces.map(province=>[geoKey(province.name),province]));
    const mapped=new Map<string,{zone:MapZone;region:MapRegion;province:MapProvince}>();
    for(const feature of geo?.features??[]){
      const province=provincesByCode.get(geoKey(feature.properties.code))??provincesByName.get(geoKey(feature.properties.name));
      if(!province)continue;
      if(!province.zoneId||!province.regionId)continue;
      const zone=zones.get(province.zoneId);const region=regions.get(province.regionId);
      if(zone?.status==='ACTIVE'&&region?.status==='ACTIVE'&&region.zoneId===zone.id){
        mapped.set(feature.id,{zone,region,province});
      }
    }
    return mapped;
  },[tree.zones,tree.regions,tree.provinces,geo]);
  const activeZones=useMemo(()=>{
    const unique=new Map<string,MapZone>();
    for(const item of assignments.values())unique.set(item.zone.id,item.zone);
    return [...unique.values()].sort((a,b)=>a.code.localeCompare(b.code));
  },[assignments]);
  const features=geo?.features??[];
  const insetCodes=new Set(['EC-W']);
  const mainFeatures=features.filter(feature=>!insetCodes.has(feature.properties.code));
  const insetFeatures=features.filter(feature=>insetCodes.has(feature.properties.code));
  const mainProject=useMemo(()=>projector(mainFeatures,{x:82,y:8,width:360,height:302}),[geo]);
  const insetProject=useMemo(()=>projector(insetFeatures,{x:8,y:198,width:66,height:72}),[geo]);
  const labels=useMemo(()=>activeZones.map(zone=>{
    const centers=features.flatMap(feature=>{
      if(assignments.get(feature.id)?.zone.id!==zone.id||!feature.properties.labelPoint)return [];
      const project=insetCodes.has(feature.properties.code)?insetProject:mainProject;
      return project?[project(feature.properties.labelPoint)]:[];
    });
    const total=centers.reduce((sum,point)=>[sum[0]+point[0],sum[1]+point[1]] as MapPoint,[0,0] as MapPoint);
    return centers.length?{zone,x:total[0]/centers.length,y:total[1]/centers.length}:null;
  }).filter((label):label is {zone:MapZone;x:number;y:number}=>Boolean(label)),[activeZones,assignments,features,mainProject,insetProject]);

  return <div className="ter-map-wrap">
    {geo&&mainProject?<svg className="ter-operational-map" viewBox="0 0 450 320" role="img" aria-label={`Mapa operacional de ${geo.countryName} según Zonas y Regiones activas`}>
      {insetFeatures.length>0&&<rect className="ter-map-inset-border" x="4" y="190" width="74" height="104" rx="6"/>}
      {mainFeatures.map(feature=>{const item=assignments.get(feature.id);return <path key={feature.id} fillRule="evenodd" className={`ter-province-shape ${item?'assigned':'pending'}`} d={geoPath(feature,mainProject)} fill={item?zoneColor(item.zone):'var(--cj-surface-selected)'}><title>{item?`${feature.properties.name} · ${item.zone.name} · ${item.region.name}`:`${feature.properties.name} · Sin Zona y Región activas`}</title></path>})}
      {insetProject&&insetFeatures.map(feature=>{const item=assignments.get(feature.id);return <path key={feature.id} fillRule="evenodd" className={`ter-province-shape ${item?'assigned':'pending'}`} d={geoPath(feature,insetProject)} fill={item?zoneColor(item.zone):'var(--cj-surface-selected)'}><title>{item?`${feature.properties.name} · ${item.zone.name} · ${item.region.name}`:`${feature.properties.name} · Sin Zona y Región activas`}</title></path>})}
      {insetFeatures.length>0&&<text className="ter-map-inset-label" x="41" y="288">Galápagos</text>}
      {labels.map(({zone,x,y})=><text key={zone.id} className="ter-zone-map-label" x={x} y={y}>{zone.code}</text>)}
    </svg>:<div className="ter-map-unavailable"><MapIcon size={24}/><strong>Mapa no disponible</strong><span>{error||'CORE no devolvió geometrías para el país seleccionado.'}</span></div>}
    <div className="ter-map-legend">
      {activeZones.map(zone=><div key={zone.id}><i className="zone-dot" style={{background:zoneColor(zone)}}/><span>{zone.name} ({zone.code})</span></div>)}
      {!activeZones.length&&<div className="ter-map-empty">Sin Zonas y Regiones activas para representar.</div>}
      <div className="ter-map-note"><MapIcon size={14}/>Mapa base {geo?.countryName||'Ecuador'}; la estructura inferior es la configuración vigente.</div>
    </div>
  </div>
}

export type DashboardProvinceCount={code:string;name:string;points:number;status?:string;geometryJson?:string};
export type DashboardProvinceSubdivision={code:string;name:string;status?:string;geometryJson?:string};

export function DashboardProvinceMap({provinces,subdivisions=[]}:{provinces:DashboardProvinceCount[];subdivisions?:DashboardProvinceSubdivision[]}){
  const byCode=new Map(provinces.map(province=>[province.code,province]));
  const maxPoints=Math.max(1,...provinces.map(province=>province.points));
  const totalPoints=provinces.reduce((sum,province)=>sum+province.points,0);
  const catalog=subdivisions.length?subdivisions:provinces;
  const shapes=catalog.flatMap(province=>{if(province.status&&province.status!=='ACTIVE')return[];const shape=geometryMapShape(province.geometryJson);return shape?[{province,shape}]:[]});
  const isIsland=(province:DashboardProvinceSubdivision)=>['galapagos','galapagos islands'].includes(geoKey(province.name))||['GAL','EC-W'].includes(province.code.toUpperCase());
  const mainland=shapes.filter(item=>!isIsland(item.province));
  const islands=mainland.length?shapes.filter(item=>isIsland(item.province)):[];
  const mainShapes=mainland.length?mainland:shapes;
  const mainBounds=shapeBounds(mainShapes.map(item=>item.shape));
  const islandBounds=shapeBounds(islands.map(item=>item.shape));
  const mainFrame:MapFrame=islands.length?{x:100,y:12,width:382,height:290}:{x:18,y:12,width:464,height:290};
  const islandFrame:MapFrame={x:14,y:206,width:84,height:76};
  const active=provinces.filter(province=>province.points>0).sort((a,b)=>b.points-a.points||a.name.localeCompare(b.name,'es'));
  return <div className="dash-v6-map-wrap">
    <div className="dash-v6-map-stage">
    {shapes.length?<svg className="dash-v6-ecuador-map" viewBox="0 0 500 320" role="img" aria-label={`Mapa de subdivisiones CORE con ${totalPoints} puntos operativos en ${active.length} provincias`}>
      {islands.length>0&&<><rect className="dash-v6-map-inset" x="8" y="196" width="96" height="96" rx="10"/><text className="dash-v6-map-inset-label" x="56" y="306">Galápagos</text></>}
      {shapes.map(({province,shape})=>{
        const count=byCode.get(province.code)?.points??0;
        const island=islands.length>0&&isIsland(province);
        const bounds=island?islandBounds:mainBounds;
        const frame=island?islandFrame:mainFrame;
        const ring=shapeRings(shape).slice().sort((a,b)=>b.length-a.length)[0];
        const center=ring?.reduce((sum,point)=>{const [x,y]=bounds?projectDynamicPoint(point,bounds,frame):[0,0];return [sum[0]+x,sum[1]+y] as MapPoint},[0,0] as MapPoint);
        const x=center&&ring.length?center[0]/ring.length:0;const y=center&&ring.length?center[1]/ring.length:0;
        const mapped=byCode.get(province.code);
        return <g key={province.code} className={`dash-v6-map-province ${count?'has-points':''}`}>
          <path d={bounds?dynamicMapPath(shape,bounds,frame):''} fill={count?'var(--cj-viz-1)':'var(--cj-surface-selected)'} fillOpacity={count?0.65+(count/maxPoints)*0.35:1}>
            <title>{mapped?.name||province.name}: {count} punto{count===1?'':'s'}</title>
          </path>
          {count>0&&<g className="dash-v6-map-marker" transform={`translate(${x} ${y})`}><circle r="11"/><text y="3.5">{count}</text></g>}
        </g>
      })}
    </svg>:<div className="dash-v6-map-empty">CORE aún no entrega geometrías para este país.</div>}
    </div>
    <div className="dash-v6-map-legend">{shapes.length>0&&<><span><i className="low"/>Sin puntos</span><span><i className="high"/>Con puntos</span></>}<strong>{totalPoints} punto{totalPoints===1?'':'s'} · {active.length} provincia{active.length===1?'':'s'}</strong></div>
    {active.length>0&&<div className="dash-v6-map-active" aria-label="Provincias con puntos operativos">{active.slice(0,3).map(province=><div key={province.code}><span>{province.name}</span><strong>{province.points} punto{province.points===1?'':'s'}</strong></div>)}{active.length>3&&<small>Y {active.length-3} provincias más</small>}</div>}
  </div>
}
