import {ApiError} from '../../../api';
import {MATRIX_HEADER_HEIGHT,VERTICAL_POINT_OVERSCAN_PX} from '../constants';
import type {Assignment,PointLayout,Post} from '../types';
import {toFixedDigits} from '../../../lib/format';

import {errorMessage as describeError} from '../../../lib/errors';
export function errorMessage(error:unknown){return describeError(error)}
export function icClass(ic?:number){if(ic==null)return 'neutral';if(ic>=90)return 'good';if(ic>=80)return 'warn';if(ic>=70)return 'orange';return 'bad'}
/** El API conserva el ID en escala 0–10; Asignaciones lo presenta sobre 100. */
export function formatIdScore(score:unknown){if(typeof score!=='number'||!Number.isFinite(score))return '—';return toFixedDigits(score*10,1).replace(/\.0$/,'')}
export function formatIdOutOf100(score:unknown){const value=formatIdScore(score);return value==='—'?value:`${value}/100`}
export function formatAssignmentWarning(message:string){
  const match=/^ID (\d+(?:\.\d+)?) menor al mínimo TIER (.+?) \((\d+(?:\.\d+)?)\): alerta, no bloqueo\.$/.exec(message);
  return match?`ID ${formatIdOutOf100(Number(match[1]))} menor al mínimo TIER ${match[2]} (${formatIdOutOf100(Number(match[3]))}): alerta, no bloqueo.`:message;
}
export function idTrend(score:unknown){if(typeof score!=='number'||!Number.isFinite(score))return ['—','—','—'];return [formatIdScore(Math.max(0,score-.8)),formatIdScore(Math.max(0,score-.4)),formatIdScore(score)]}
export function metricClass(v:number){if(v>=90)return 'metric-green';if(v>=80)return 'metric-yellow';if(v>=70)return 'metric-orange';return 'metric-red'}
export function tierMinimum(tier?:string|null){return tier?.toUpperCase()==='IV'?9.5:tier?.toUpperCase()==='III'?8.5:tier?.toUpperCase()==='II'?7.5:6.5}
export function isFormTarget(target:EventTarget|null){const el=target as HTMLElement|null;return Boolean(el?.closest?.('input,textarea,select,[contenteditable="true"]'))}
export function normalizeName(v:string){return v.trim().toLocaleLowerCase('es-EC').replace(/\s+/g,' ')}
export function compactAssignmentName(v:string){const parts=v.trim().split(/\s+/).filter(Boolean);if(!parts.length)return v;if(parts.length===1)return parts[0];const firstSurname=parts[0],firstName=parts.length>=3?parts[2]:parts[1];return `${firstName[0]?.toUpperCase()??''}. ${firstSurname}`;}
export function assignmentTooltip(a:Assignment){const identificationNumber=a.identificationNumber?.trim();return identificationNumber?`${a.employeeName}\nCédula: ${identificationNumber}`:a.employeeName}
export function assignmentCardState(a:Assignment,post:Post){return post.targetType==='COORDINATION'?'assignment-card-green':a.ic!=null&&a.ic>=100&&a.idScore!=null&&a.idScore>=tierMinimum(post.tier)?'assignment-card-green':'assignment-card-amber'}
export function verticalPointRange(layouts:PointLayout[],scrollTop:number,viewportHeight:number){
  if(!layouts.length)return{start:0,end:0};
  const visibleTop=Math.max(0,scrollTop-MATRIX_HEADER_HEIGHT),startY=Math.max(0,visibleTop-VERTICAL_POINT_OVERSCAN_PX),endY=visibleTop+Math.max(viewportHeight,300)+VERTICAL_POINT_OVERSCAN_PX;
  let start=0;while(start<layouts.length&&layouts[start].bottom<startY)start++;
  let end=start;while(end<layouts.length&&layouts[end].top<=endY)end++;
  if(end===start&&start<layouts.length)end=start+1;
  return{start,end};
}
export function sameSet<T>(a:Set<T>,b:Set<T>){if(a===b)return true;if(a.size!==b.size)return false;for(const x of a)if(!b.has(x))return false;return true}
