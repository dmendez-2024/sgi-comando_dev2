-- =====================================================================================
-- Auditoría independiente, solo lectura, de los cambios de este ciclo en el Dashboard:
--   KPI01 Cobertura operacional (ventana válida de relevo T-59..T+120)
--   KPI05 Relevos tardíos (pendiente tardío + ejecutado tardío, criterio provisional)
--   KPI07 Incidentes críticos abiertos AHORA (panics y reportes críticos), desde las tablas
--     fuente, sin pasar por la tabla derivada dashboard_critical_case_history
--   KPI08 Ruta de supervisión, ventana de "dos turnos" (sección 3, regla 5, provisional)
--   HT/TPR Histograma de minutos de retraso y tiempo promedio de resolución del relevo tardío
--
-- Objetivo (sección 6 del documento de Gerencia): reconciliar la UI/API contra una consulta
-- escrita de forma independiente (no copiada del código Java), para detectar si el bug
-- original hubiera sido reintroducido por error. Si las dos vías dan números distintos,
-- hay un problema real que investigar — no asumir que la independiente está mal.
--
-- Cómo usar: conectar con psql al Postgres de DEV (puerto host 56432, ver docker-compose.yml),
-- fijar las variables de la sección "Parámetros" y ejecutar cada bloque. Comparar cada
-- resultado contra la respuesta de:
--   GET /api/dashboard/operational-coverage?weekStart=...&companyId=...&clientId=...
--   GET /api/dashboard/metrics?weekStart=...&companyId=...&clientId=...
--   GET /api/dashboard/supervision-route-compliance?weekStart=...&companyId=...&clientId=...&view=week
-- =====================================================================================

-- ---------------------------------------------------------------------------
-- Parámetros: ajustar antes de ejecutar.
-- ---------------------------------------------------------------------------
\set tenant '''00000000-0000-0000-0000-000000000000'''   -- instance_country_id real
\set company '''00000000-0000-0000-0000-000000000000'''  -- companyId del filtro en la UI
\set week_from '''2026-12-14 00:00:00-05'''               -- lunes 00:00 America/Guayaquil de la semana a auditar
\set week_to '''2026-12-21 00:00:00-05'''                 -- lunes siguiente (exclusivo)
\set cutoff 'now()'                                       -- instante de corte; usar now() salvo que se quiera reproducir un corte pasado exacto

-- =====================================================================================
-- KPI01 — Cobertura operacional
-- Formulación independiente: un turno exigible está "cubierto" si existe un relief_event
-- con ejecución válida (no nula) dentro de [inicio_turno-59min, inicio_turno+120min], y
-- esa ejecución ya ocurrió al corte. Se usa LEFT JOIN LATERAL en vez del EXISTS del código,
-- y se exige haber pasado T+120 (sh.starts_at+2h<=corte) para que el turno ya sea evaluable,
-- igual que hace el código.
-- =====================================================================================
with turno as (
    select sh.id, sh.post_id, sh.starts_at
    from shift_occurrence sh
    join post po on po.id = sh.post_id and po.instance_country_id = sh.instance_country_id
    join point p on p.id = po.point_id and p.instance_country_id = po.instance_country_id
    join service sv on sv.id = p.service_id and sv.instance_country_id = p.instance_country_id
    where sh.instance_country_id = :tenant
      and p.company_id = :company
      and p.status = 'ACTIVE'
      and sh.required = true
      and sh.starts_at >= :week_from and sh.starts_at < :week_to
      and sh.starts_at + interval '120 minutes' <= :cutoff
      and (p.operational_transition_until is null or sh.starts_at >= p.operational_transition_until)
),
relevo_valido as (
    select t.id as shift_id, min(r.executed_at) as primera_ejecucion_valida
    from turno t
    left join lateral (
        select r.executed_at
        from relief_event r
        where r.instance_country_id = :tenant
          and r.executed_at is not null
          and r.executed_at <= :cutoff
          and r.executed_at >= t.starts_at - interval '59 minutes'
          and r.executed_at <= t.starts_at + interval '120 minutes'
          and (r.shift_occurrence_id = t.id
               or (r.shift_occurrence_id is null and r.post_id = t.post_id and r.planned_at = t.starts_at))
    ) r on true
    group by t.id
)
select
    count(*) filter (where primera_ejecucion_valida is null) as puestos_o_turnos_sin_cobertura,
    count(*) as turnos_evaluados,
    round(100.0 * count(*) filter (where primera_ejecucion_valida is null) / nullif(count(*), 0), 1) as pct_incumplimiento
from relevo_valido;
-- Comparar "turnos_evaluados" y el conteo "sin cobertura" contra evaluatedShifts/uncoveredShifts
-- de /api/dashboard/operational-coverage (la UI agrupa además por puesto; este bloque es a nivel turno).

-- =====================================================================================
-- KPI05 — Relevos tardíos (criterio PROVISIONAL, pendiente de ratificación de Gerencia)
-- D = todos los turnos exigibles cuyo relevo ya debía registrarse (T-10 <= corte).
-- N = pendientes tardíos (sin ejecución válida aún, no pasó T+120) + ejecutados tardíos
--     (ejecución válida en (T-10, T+120]). "No realizado" (venció T+120 sin ejecución) NO
--     entra al numerador, según el documento.
-- =====================================================================================
with exigible as (
    select sh.id as shift_id, sh.post_id, sh.starts_at
    from shift_occurrence sh
    join assignment_plan ap on ap.instance_country_id = sh.instance_country_id
    join post po on po.id = sh.post_id and po.instance_country_id = sh.instance_country_id
    join point p on p.id = po.point_id and p.instance_country_id = po.instance_country_id
    join service sv on sv.id = p.service_id and sv.instance_country_id = p.instance_country_id
    where sh.instance_country_id = :tenant
      and p.company_id = :company
      and sh.required = true
      and sh.starts_at >= :week_from and sh.starts_at < :week_to
      and sh.starts_at - interval '10 minutes' <= :cutoff
      and exists (
          select 1 from operational_assignment a
          where a.instance_country_id = sh.instance_country_id and a.shift_occurrence_id = sh.id
            and a.status <> 'REMOVED' and coalesce(a.actual_employee_id, a.employee_id) is not null
            and ap.id = a.assignment_plan_id and ap.status in ('PUBLISHED', 'CLOSED')
      )
),
puntual as (
    select e.shift_id
    from exigible e
    where exists (
        select 1 from relief_event r
        where r.instance_country_id = :tenant and r.executed_at is not null
          and (r.shift_occurrence_id = e.shift_id
               or (r.shift_occurrence_id is null and r.post_id = e.post_id and r.planned_at = e.starts_at))
          and r.executed_at >= e.starts_at - interval '59 minutes'
          and r.executed_at <= e.starts_at - interval '10 minutes'
    )
),
tardio as (
    select e.shift_id,
           exists (
               select 1 from relief_event r
               where r.instance_country_id = :tenant and r.executed_at is not null
                 and (r.shift_occurrence_id = e.shift_id
                      or (r.shift_occurrence_id is null and r.post_id = e.post_id and r.planned_at = e.starts_at))
                 and r.executed_at > e.starts_at - interval '10 minutes'
                 and r.executed_at <= e.starts_at + interval '120 minutes'
                 and r.executed_at <= :cutoff
           ) as ejecutado_tardio
    from exigible e
    where e.shift_id not in (select shift_id from puntual)
)
select
    (select count(*) from exigible) as d_exigibles,
    (select count(*) from tardio where ejecutado_tardio or (not ejecutado_tardio and :cutoff::timestamptz <
        (select starts_at from exigible where shift_id = tardio.shift_id) + interval '120 minutes')) as n_tardios,
    round(100.0 * (select count(*) from tardio where ejecutado_tardio or (not ejecutado_tardio and :cutoff::timestamptz <
        (select starts_at from exigible where shift_id = tardio.shift_id) + interval '120 minutes'))
        / nullif((select count(*) from exigible), 0), 1) as pct_tardios
from tardio limit 1;
-- Comparar contra lateReliefs/requiredReliefs/lateReliefPct de /api/dashboard/metrics.

-- =====================================================================================
-- KPI08 — Ruta de supervisión, ventana "dos turnos" (PROVISIONAL, sección 3 regla 5)
-- Reconstruye a mano el turno vigente al corte (07:00 o 19:00 America/Guayaquil más
-- cercano hacia atrás) y el inmediatamente anterior, para verificar que coincide con
-- twoShiftWindowFrom/twoShiftWindowTo que devuelve la API.
-- =====================================================================================
select
    date_trunc('day', :cutoff::timestamptz at time zone 'America/Guayaquil') +
        case when extract(hour from :cutoff::timestamptz at time zone 'America/Guayaquil') < 7
                 then interval '19 hours' - interval '1 day'
             when extract(hour from :cutoff::timestamptz at time zone 'America/Guayaquil') < 19
                 then interval '7 hours'
             else interval '19 hours' end
        as turno_vigente_inicio_local,
    (date_trunc('day', :cutoff::timestamptz at time zone 'America/Guayaquil') +
        case when extract(hour from :cutoff::timestamptz at time zone 'America/Guayaquil') < 7
                 then interval '19 hours' - interval '1 day'
             when extract(hour from :cutoff::timestamptz at time zone 'America/Guayaquil') < 19
                 then interval '7 hours'
             else interval '19 hours' end
        - interval '12 hours') as ventana_dos_turnos_desde_local,
    (date_trunc('day', :cutoff::timestamptz at time zone 'America/Guayaquil') +
        case when extract(hour from :cutoff::timestamptz at time zone 'America/Guayaquil') < 7
                 then interval '19 hours' - interval '1 day'
             when extract(hour from :cutoff::timestamptz at time zone 'America/Guayaquil') < 19
                 then interval '7 hours'
             else interval '19 hours' end
        + interval '12 hours') as ventana_dos_turnos_hasta_local;
-- Comparar contra twoShiftWindowFrom/twoShiftWindowTo (convertidos a America/Guayaquil)
-- de /api/dashboard/supervision-route-compliance?...&view=week (sin shiftStart).

-- =====================================================================================
-- KPI07 — Incidentes críticos abiertos AHORA (fuente directa, independiente de la tabla
-- derivada dashboard_critical_case_history y del disparador sgi_record_dashboard_critical
-- de V211__dashboard_critical_case_history.sql). Reproduce la MISMA regla de "abierto" que
-- ese disparador usa para cada tipo de fuente, pero leyendo las tablas vivas directamente,
-- para validar el estado ACTUAL (no un corte histórico pasado, que exige el historial SCD
-- y queda fuera de esta auditoría).
-- =====================================================================================
select
    (select count(*) from operator_panic_alarm pa
        join point p on p.id = pa.point_id and p.instance_country_id = pa.instance_country_id
        where pa.instance_country_id = :tenant and coalesce(pa.company_id, p.company_id) = :company
          and pa.status in ('NEW', 'ACKNOWLEDGED') and pa.resolved_at is null
    ) as panics_activos_ahora,
    (select count(*) from operator_operational_report r
        join point p on p.id = r.point_id and p.instance_country_id = r.instance_country_id
        where r.instance_country_id = :tenant and p.company_id = :company
          and r.report_type = 'INCIDENT' and r.severity = 'CRITICAL'
          and r.status not in ('FINALIZED', 'CLOSED', 'RESOLVED', 'DISCARDED', 'DRAFT')
          and coalesce(r.routing_status, '') not in ('FINALIZED', 'CLOSED', 'RESOLVED')
    ) as reportes_criticos_abiertos_ahora,
    (select count(*) from incident_notification n
        join point p on p.id = n.point_id and p.instance_country_id = n.instance_country_id
        where n.instance_country_id = :tenant and p.company_id = :company
          and n.status = 'FINALIZED' and n.payload_json::jsonb ->> 'severity' = 'CRITICAL'
          and n.operational_report_id is null
    ) as notificaciones_criticas_abiertas_ahora;
-- Comparar contra activePanicAlarms/unresolvedCriticalIncidents de GET /api/dashboard/critical-incidents
-- (sin weekStart/con la semana actual): reportes_criticos_abiertos_ahora + notificaciones_criticas_abiertas_ahora
-- debería aproximarse a unresolvedCriticalIncidents (la API además aplica cohortes por ventana/semana,
-- así que un desfase pequeño en semanas con casos que cruzan el corte es esperable; una diferencia grande
-- sí amerita investigar). Si operator_operational_report.status ya no admite 'FINALIZED'/'CLOSED'/'RESOLVED'/'DRAFT'
-- (ver V111__operational_report_workflow.sql), esos literales quedan inertes en la regla original y aquí se
-- replican igual para no "corregir" en la auditoría algo que no se pidió corregir en el código.

-- =====================================================================================
-- HT/TPR — Histograma de minutos de retraso y tiempo promedio de resolución del relevo
-- tardío ejecutado. Formulación independiente: usa row_number() ascendente por executed_at
-- para quedarse con "la primera ejecución tardía válida" en vez del DISTINCT ON + NOT EXISTS
-- del endpoint /api/dashboard/late-relief-histogram, misma regla de negocio (caso de relevo
-- de ConsoleCaseResource: abre en T-10, resuelve al ejecutarse), mecánica SQL distinta.
-- =====================================================================================
with exigible as (
    select sh.id as shift_id, sh.post_id, sh.starts_at
    from shift_occurrence sh
    join assignment_plan ap on ap.instance_country_id = sh.instance_country_id
    join post po on po.id = sh.post_id and po.instance_country_id = sh.instance_country_id
    join point p on p.id = po.point_id and p.instance_country_id = po.instance_country_id
    join service sv on sv.id = p.service_id and sv.instance_country_id = p.instance_country_id
    where sh.instance_country_id = :tenant
      and p.company_id = :company
      and sh.required = true
      and sh.starts_at >= :week_from and sh.starts_at < :week_to
      and sh.starts_at - interval '10 minutes' <= :cutoff
      and exists (
          select 1 from operational_assignment a
          where a.instance_country_id = sh.instance_country_id and a.shift_occurrence_id = sh.id
            and a.status <> 'REMOVED' and coalesce(a.actual_employee_id, a.employee_id) is not null
            and ap.id = a.assignment_plan_id and ap.status in ('PUBLISHED', 'CLOSED')
      )
      and not exists (
          select 1 from relief_event r
          where r.instance_country_id = :tenant and r.executed_at is not null
            and (r.shift_occurrence_id = sh.id
                 or (r.shift_occurrence_id is null and r.post_id = sh.post_id and r.planned_at = sh.starts_at))
            and r.executed_at >= sh.starts_at - interval '59 minutes'
            and r.executed_at <= sh.starts_at - interval '10 minutes'
      )
),
candidata as (
    select e.shift_id, r.executed_at,
           extract(epoch from (r.executed_at - (e.starts_at - interval '10 minutes'))) / 60 as minutos_retraso,
           row_number() over (partition by e.shift_id order by r.executed_at asc) as orden
    from exigible e
    join relief_event r on r.instance_country_id = :tenant
        and (r.shift_occurrence_id = e.shift_id
             or (r.shift_occurrence_id is null and r.post_id = e.post_id and r.planned_at = e.starts_at))
    where r.executed_at is not null
      and r.executed_at > e.starts_at - interval '10 minutes'
      and r.executed_at <= e.starts_at + interval '120 minutes'
      and r.executed_at <= :cutoff
),
resuelto as (select * from candidata where orden = 1)
select
    count(*) filter (where minutos_retraso > 0 and minutos_retraso <= 10) as de_0_a_10,
    count(*) filter (where minutos_retraso > 10 and minutos_retraso <= 20) as de_10_a_20,
    count(*) filter (where minutos_retraso > 20 and minutos_retraso <= 30) as de_20_a_30,
    count(*) filter (where minutos_retraso > 30 and minutos_retraso <= 60) as de_30_a_60,
    count(*) filter (where minutos_retraso > 60) as mas_de_60,
    count(*) as total_resueltos,
    round(avg(minutos_retraso), 1) as tpr_minutos
from resuelto;
-- Comparar contra GET /api/dashboard/late-relief-histogram?weekStart=...&companyId=...
-- (from0to10/from10to20/from20to30/from30to60/over60/total/tprMinutes). Si total_resueltos=0,
-- tpr_minutos debe salir NULL/N/A en ambos lados (no 0), igual que pide el documento.

-- =====================================================================================
-- PENDIENTE — no incluido en esta auditoría (ver recomendaciones al usuario):
--   KPI07 en vista "reportado en el período" (no solo "abierto ahora"): requiere reproducir
--     el historial SCD (dashboard_critical_case_history) punto-en-el-tiempo; no se hizo.
--   TPR de la tarjeta "faltos": sigue sin definición (incident_notification no tiene
--     resolved_at); no hay nada que auditar todavía.
--   Ningún JUnit (@QuarkusTest) nuevo se escribió todavía para estos casos: los existentes
--     en DashboardResourceTest.java no cubren los escenarios QA01/QA05/QA07/QA08/HT del documento.
-- =====================================================================================
