-- PostgreSQL / SGI Comando. Consulta de solo lectura.
-- Muestra las asignaciones con agente efectivo, incluyendo borradores y publicadas.
-- Para limitar a turnos vigentes o futuros, descomente la condición indicada.
SELECT
    c.name AS compania,
    pt.client_name AS cliente,
    pt.code AS punto_codigo,
    pt.name AS punto,
    po.code AS puesto_codigo,
    po.name AS puesto,
    e.full_name AS agente,
    e.identification_number AS identificacion,
    COALESCE(a.actual_employee_id, a.employee_id) AS agente_id,
    sh.starts_at AS inicio_turno,
    sh.ends_at AS fin_turno,
    a.status AS estado_asignacion,
    ap.status AS estado_plan,
    ap.week_start AS semana_plan,
    a.id AS asignacion_id,
    sh.id AS turno_id,
    pt.id AS punto_id,
    po.id AS puesto_id,
    e.id AS registro_empleado_id
FROM operational_assignment a
JOIN assignment_plan ap
  ON ap.id = a.assignment_plan_id
 AND ap.instance_country_id = a.instance_country_id
JOIN shift_occurrence sh
  ON sh.id = a.shift_occurrence_id
 AND sh.instance_country_id = a.instance_country_id
JOIN post po
  ON po.id = sh.post_id
 AND po.instance_country_id = a.instance_country_id
JOIN point pt
  ON pt.id = po.point_id
 AND pt.instance_country_id = a.instance_country_id
LEFT JOIN company c
  ON c.id = pt.company_id
 AND c.instance_country_id = a.instance_country_id
LEFT JOIN employee_operational_snapshot e
  ON e.employee_id = COALESCE(a.actual_employee_id, a.employee_id)
 AND e.instance_country_id = a.instance_country_id
WHERE a.status <> 'REMOVED'
  AND COALESCE(a.actual_employee_id, a.employee_id) IS NOT NULL
  -- AND sh.ends_at >= now()          -- Solo turnos vigentes o futuros.
  -- AND ap.status = 'PUBLISHED'      -- Solo planes publicados.
ORDER BY sh.starts_at DESC, c.name, pt.name, po.name, e.full_name;
