import type {PersonnelSort} from './types';

export const ROLE_LABEL:Record<string,string>={AGENTE_SEGURIDAD:'Agente de Seguridad',SUPERVISOR_SEGURIDAD:'Supervisor de Seguridad',ESCOLTA_SEGURIDAD:'Escolta de Seguridad',DIRECTOR_OPERACIONES_NACIONAL:'Director Nacional de Operaciones',DIRECTOR_NACIONAL:'Director Nacional de Operaciones',DIRECTOR_ZONAL:'Director Zonal de Operaciones',JEFE_REGIONAL:'Jefe Regional de Operaciones',MONITOR:'Monitor'};
export const UNAV_LABEL:Record<string,string>={MEDICAL_LEAVE:'Permiso médico',VACATION:'Vacaciones',PERMISSION:'Permisos generales'};
export const WEEKLY_REFERENCE_HOURS=44;
export const HORIZONTAL_DAY_RADIUS=120;
export const WINDOW_DAYS=HORIZONTAL_DAY_RADIUS*2+1;
export const DAY_WIDTH=118;
export const VIRTUAL_RENDER_DAYS=17;
export const VIRTUAL_BUFFER_DAYS=4;
export const PERSONNEL_PAGE_SIZE=100;
export const PERSONNEL_PREFETCH_PX=180;
export const MATRIX_HEADER_HEIGHT=59;
export const POINT_BAND_HEIGHT=46;
export const POST_MIN_HEIGHT=72;
export const SHIFT_ROW_HEIGHT=80;
export const VERTICAL_POINT_OVERSCAN_PX=720;
export const INITIAL_VERTICAL_POINT_COUNT=12;
export const COORDINATION_POINT_ID='coordination-posts';
export const COORDINATION_CLIENT='Coordinación';
export const PERSONNEL_SORT_COLUMNS:{key:PersonnelSort;label:string}[]=[{key:'PERSON',label:'Persona / Rol'},{key:'ID',label:'ID'},{key:'FREE',label:'Libre'}];
/** Foto por defecto (frontend/public/avatars). Lleva BASE_URL: en el servidor la app vive bajo /dev.comando/ o /comando/. */
export const DEFAULT_AVATAR=`${import.meta.env.BASE_URL}avatars/82000000-0000-0000-0000-000000000001.png`;
export const KAIBIL_LEADERSHIP_USERS=['presidente','ggeneral','don','dnacional','dzonal','jregional'];
/** Semanas que se conservan en memoria por Compañía (las más cercanas a la semana actual). */
export const WEEK_CACHE_LIMIT=16;
