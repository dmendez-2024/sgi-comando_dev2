import {memo,useLayoutEffect,useRef} from 'react';
import {Clock3,Info} from 'lucide-react';
import {COORDINATION_POINT_ID,ROLE_LABEL} from '../constants';
import {dayName,formatDate} from '../lib/dates';
import {cycleColor,cycleFrame,metricClass} from '../lib/rules';
import {scheduleText,shiftLabel} from '../lib/shifts';
import type {Assignment,Evaluation,Point,Post,RowDef,SelectionBounds,Shift,CellCoord} from '../types';
import MatrixCell,{type CellActions} from './MatrixCell';

type PostMetric={ic:number|null;id:number|null;hours:number};
type Coverage={required:number;assigned:number;pct:number};

export type MatrixProps={
  matrixRef:React.RefObject<HTMLDivElement|null>;onScroll:(e:React.UIEvent<HTMLDivElement>)=>void;
  today:string;renderDays:string[];leftSpacerWidth:number;rightSpacerWidth:number;
  dayHeaderClass:(date:string)=>string;onDayHeaderClick:(date:string)=>void;
  loading:boolean;topPointSpacer:number;bottomPointSpacer:number;renderedPoints:Point[];
  pointCoverage:Map<string,Coverage>;postsByPoint:Map<string,Post[]>;rowsByPost:Map<string,RowDef[]>;postMetrics:Map<string,PostMetric>;companyName:string;
  onPostClick:(post:Post)=>void;
  shiftAt:Map<string,Shift>;coordByShift:Map<string,CellCoord>;assignmentsByShift:Map<string,Assignment>;evaluations:Map<string,Evaluation>|null;
  selectedShiftIds:Set<string>;bounds:SelectionBounds|null;dragOverId:string;fillDragging:boolean;fillTargetId:string;
  copyClass:(postId:string,date:string)=>string;shiftEditable:(shift:Shift)=>boolean;bulkEditable:(shift:Shift)=>boolean;canEdit:boolean;
  cellActions:CellActions;
};

const Spacer=({width}:{width:number})=>width>0?<div className="virtual-day-spacer" style={{flex:`0 0 ${width}px`}}/>:null;

/** Información del Puesto (columna izquierda). Memo: no cambia al seleccionar o arrastrar celdas. */
const PostInfo=memo(function PostInfo({post,metrics,onClick}:{post:Post;metrics:PostMetric;onClick:(post:Post)=>void}){
  const isCoordination=post.targetType==='COORDINATION';
  return <div className="post-info-v04 spreadsheet-post-info compact-post-info" onClick={()=>onClick(post)}>
    <div className="post-info-headline"><div className="post-info-title"><strong>{post.code}</strong><span>{post.name}</span></div>{isCoordination?<div className="post-tier-inline"><span>COO</span><b>{post.coordinationType==='SUPERVISION'?'SUP':'MON'}</b></div>:<div className={`post-tier-inline post-tier-${post.tier}`}><span>TIER</span><b>{post.tier}</b></div>}</div>
    <em>{metrics.hours} h/semana requeridas</em>
        {isCoordination?<div className="post-metrics"><span>Rol: <b>{ROLE_LABEL[post.requiredRoleCode??'']??post.requiredRoleCode}</b></span><span>{post.routeName?`Ruta: ${post.routeName}`:'Sin ruta requerida'}</span></div>:<div className="post-metrics">IC: <b className={metrics.ic==null?'':metricClass(metrics.ic)}>{metrics.ic==null?'—':`${metrics.ic}%`}</b><span>ID: <b className={metrics.id==null?'':metricClass(metrics.id)}>{metrics.id==null?'—':`${metrics.id}/100`}</b></span></div>}
    <div className={`cycle-chip ${post.cycleLengthDays?'':'missing'}`} style={post.cycleLengthDays&&post.cycleAnchorDate?{borderColor:cycleColor(post.id),color:cycleColor(post.id)}:undefined}>{post.cycleLengthDays?<><b>{post.rotationCode}</b><span>Ciclo {post.cycleLengthDays} días</span></>:<span>Ciclo no informado</span>}</div>
    <button type="button" className="post-more"><Info size={11}/>{isCoordination?'Información de Coordinación':'Más información'}</button>
  </div>;
});

/** Etiqueta de la fila de turno. Memo: solo depende de la fila. */
const ShiftRowLabel=memo(function ShiftRowLabel({row,rowCount}:{row:RowDef;rowCount:number}){
  return <div className="shift-label spreadsheet-shift-label"><Clock3 size={15}/><div><strong>{shiftLabel(row.representative,rowCount)}</strong><span title={row.scheduleTitle}>{row.variableSchedule?'Horario variable':scheduleText(row.representative)}</span></div></div>;
});

const EMPTY_METRIC:PostMetric={ic:null,id:null,hours:0};
const FULL_COVERAGE:Coverage={required:0,assigned:0,pct:100};

export default function AssignmentMatrix(p:MatrixProps){
  const {renderDays,leftSpacerWidth,rightSpacerWidth,today,cellActions}=p;
  // Alto real de la cabecera de días: la franja de cada Punto queda fija justo debajo al hacer scroll.
  const daysRef=useRef<HTMLDivElement>(null);
  useLayoutEffect(()=>{const head=daysRef.current,wrap=p.matrixRef.current;if(!head||!wrap)return;const update=()=>wrap.style.setProperty('--asi-days-h',`${head.offsetHeight}px`);update();const observer=new ResizeObserver(update);observer.observe(head);return()=>observer.disconnect()},[p.matrixRef]);
  return <div className="assignment-matrix-wrap spreadsheet-matrix" ref={p.matrixRef} onMouseLeave={()=>cellActions.hover('')} onScroll={p.onScroll}>
    <div className="matrix-days spreadsheet-days" ref={daysRef}><div className="matrix-corner">Puesto / Turno</div><Spacer width={leftSpacerWidth}/>{renderDays.map(d=><div key={d} data-date-header={d} className={`day-head ${p.dayHeaderClass(d)}`} onMouseEnter={()=>cellActions.hover(d)} onClick={()=>p.onDayHeaderClick(d)}><strong>{dayName(d)}</strong><span>{new Date(`${d}T12:00:00`).getDate()}</span><small>{formatDate(d)}</small></div>)}<Spacer width={rightSpacerWidth}/></div>
    {p.loading?<div className="matrix-loading">Cargando timeline operacional…</div>:<>
      {p.topPointSpacer>0&&<div className="virtual-point-spacer" style={{height:p.topPointSpacer}} aria-hidden="true"/>}
      {p.renderedPoints.map(point=>{
        const coverage=p.pointCoverage.get(point.id)??FULL_COVERAGE,posts=p.postsByPoint.get(point.id)??[],coordination=point.id===COORDINATION_POINT_ID;
        const subtitle=coordination?`Compañía: ${p.companyName||'—'} · Supervisión y Monitoreo`:`Cliente: ${point.clientName} · Ciudad: ${point.city}`;
        return <div className={`point-assignment-block spreadsheet-point ${coordination?'coordination-assignment-block':''}`} key={point.id}>
          <div className={`point-band ${coverage.pct===100?'complete':coverage.pct>=80?'partial':'critical'}`}><div className="point-band-sticky"><div className="point-band-meta"><strong className="point-band-title" title={point.name}>{point.name}</strong><span className="point-band-subtitle" title={subtitle}>{subtitle}</span></div><b className="point-band-coverage">Asignación {coverage.pct}%</b></div><div className="point-band-fill" aria-hidden="true"/></div>
          {posts.map(post=>{const postRows=p.rowsByPost.get(post.id)??[];return <div className="post-assignment spreadsheet-post" key={post.id}>
            <PostInfo post={post} metrics={p.postMetrics.get(post.id)??EMPTY_METRIC} onClick={p.onPostClick}/>
            <div className="post-shift-rows spreadsheet-shift-rows">{postRows.map((row,rowInPost)=><div className="shift-row spreadsheet-row" key={row.rowKey}>
              <ShiftRowLabel row={row} rowCount={new Set(postRows.map(item=>item.representative.shiftCode)).size}/>
              <Spacer width={leftSpacerWidth}/>
              {renderDays.map(d=>{
                const s=p.shiftAt.get(`${row.rowKey}|${d}`);const past=d<today;const copyClass=p.copyClass(post.id,d);
                const cy=cycleFrame(post,d,rowInPost,postRows.length);
                if(!s)return <MatrixCell key={d} date={d} past={past} copyClass={copyClass} post={post} selected={false} bottomRight={false} editable={false} bulkOk={false} canEdit={p.canEdit} dragOver={false} fillDragging={false} fillTarget={false} actions={cellActions}
                  cycleShadow={cy?.shadow} cycleTint={cy?.tint} cycleTitle={cy?.title}/>;
                const selected=p.selectedShiftIds.has(s.id);const coord=p.coordByShift.get(s.id);const b=p.bounds;
                const bottomRight=Boolean(selected&&b&&coord&&coord.rowIndex===b.maxRow&&coord.dayIndex===b.maxDay);
                return <MatrixCell key={d} date={d} past={past} copyClass={copyClass} post={post} shift={s}
                  assignment={p.assignmentsByShift.get(s.id)} evaluation={p.evaluations?.get(s.id)}
                  selected={selected} bottomRight={bottomRight} editable={p.shiftEditable(s)} bulkOk={p.bulkEditable(s)} canEdit={p.canEdit}
                  dragOver={p.dragOverId===s.id} fillDragging={p.fillDragging} fillTarget={p.fillTargetId===s.id} actions={cellActions}
                  cycleShadow={cy?.shadow} cycleTint={cy?.tint} cycleTitle={cy?.title}/>;
              })}
              <Spacer width={rightSpacerWidth}/>
            </div>)}</div>
          </div>})}
        </div>;
      })}
      {p.bottomPointSpacer>0&&<div className="virtual-point-spacer" style={{height:p.bottomPointSpacer}} aria-hidden="true"/>}
    </>}
  </div>;
}
