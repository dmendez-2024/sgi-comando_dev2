-- Inventario de configuraciones VISINT actuales (solo lectura, PostgreSQL).
-- Ejecutar con: psql -X -v ON_ERROR_STOP=1 -d <base> -f docs/VISINT_CONFIGURADORES.sql
-- Requiere las migraciones V55 y V56 aplicadas.
-- No identifica al autor historico de cada activacion: las tablas hijas no guardan
-- ese usuario ni estos recursos emiten audit_event por cambio VISINT.
-- ultimo_editor_contexto es el ultimo editor del protocolo/puesto/consigna;
-- pudo haber editado otro dato. No debe presentarse como autor comprobado de VISINT.
-- Solo muestra registros actualmente activados o con umbral propio configurado.

WITH configuraciones AS (
  SELECT 'PATRULLA / HITO'::text AS origen, cp.instance_country_id,
         pp.id AS protocolo_id, pp.code AS protocolo_codigo, pp.version_no AS version,
         pp.status AS estado_protocolo, pd.code AS elemento_padre_codigo,
         cp.id AS elemento_id, cp.code AS elemento_codigo, cp.name AS elemento_nombre,
         cp.visint_enabled AS visint_activo, cp.match_threshold AS umbral_propio,
         cp.updated_at AS actualizado_elemento,
         pp.updated_by_username AS ultimo_editor_contexto,
         'Protocolo de patrulla; atribucion indirecta'::text AS alcance_usuario,
         pt.id AS punto_id, pt.code AS punto_codigo, pt.name AS punto_nombre,
         po.id AS puesto_id, po.code AS puesto_codigo, po.name AS puesto_nombre
  FROM patrol_checkpoint cp
  JOIN patrol_definition pd ON pd.id = cp.patrol_definition_id AND pd.instance_country_id = cp.instance_country_id
  JOIN patrol_protocol pp ON pp.id = pd.protocol_id AND pp.instance_country_id = cp.instance_country_id
  JOIN post po ON po.id = pp.post_id AND po.instance_country_id = cp.instance_country_id
  JOIN point pt ON pt.id = po.point_id AND pt.instance_country_id = cp.instance_country_id
  WHERE cp.visint_enabled OR cp.match_threshold IS NOT NULL

  UNION ALL

  SELECT 'CONSIGNA / EVIDENCIA', e.instance_country_id,
         pr.id, pr.code, pr.version_no, pr.status, c.code,
         e.id, NULL::varchar, e.name, e.visint_enabled, e.match_threshold,
         e.updated_at, c.updated_by_username,
         'Consigna; atribucion indirecta',
         pt.id, pt.code, pt.name,
         NULL::uuid, NULL::varchar, NULL::varchar
  FROM consignment_evidence e
  JOIN consignment c ON c.id = e.consignment_id AND c.instance_country_id = e.instance_country_id
  JOIN consignment_protocol pr ON pr.id = c.protocol_id AND pr.instance_country_id = e.instance_country_id
  JOIN point pt ON pt.id = c.point_id AND pt.instance_country_id = e.instance_country_id
  WHERE e.visint_enabled OR e.match_threshold IS NOT NULL

  UNION ALL

  SELECT 'BITACORA / CAMPO', f.instance_country_id,
         pr.id, pr.code, pr.version_no, pr.status, f.section,
         f.id, NULL::varchar, f.name, f.visint_enabled, f.match_threshold,
         f.updated_at, pr.updated_by_username,
         'Protocolo de bitacora; atribucion indirecta',
         pt.id, pt.code, pt.name,
         po.id, po.code, po.name
  FROM logbook_protocol_field f
  JOIN logbook_protocol pr ON pr.id = f.protocol_id AND pr.instance_country_id = f.instance_country_id
  JOIN post po ON po.id = pr.post_id AND po.instance_country_id = f.instance_country_id
  JOIN point pt ON pt.id = po.point_id AND pt.instance_country_id = f.instance_country_id
  WHERE f.visint_enabled OR f.match_threshold IS NOT NULL

  UNION ALL

  SELECT 'RELEVO / PUESTO', cfg.instance_country_id,
         NULL::uuid, NULL::varchar, NULL::integer, NULL::varchar, NULL::varchar,
         cfg.id, po.code, po.name, cfg.station_visint_enabled, cfg.station_match_threshold,
         cfg.updated_at, cfg.updated_by_username,
         'Configuracion del puesto; ultimo editor, no necesariamente de VISINT',
         pt.id, pt.code, pt.name,
         po.id, po.code, po.name
  FROM post_operational_config cfg
  JOIN post po ON po.id = cfg.post_id AND po.instance_country_id = cfg.instance_country_id
  JOIN point pt ON pt.id = po.point_id AND pt.instance_country_id = cfg.instance_country_id
  WHERE cfg.station_visint_enabled OR cfg.station_match_threshold IS NOT NULL
)
SELECT c.instance_country_id, co.name AS compania, cl.name AS cliente,
       c.punto_codigo, c.punto_nombre, c.puesto_codigo, c.puesto_nombre,
       c.origen, c.protocolo_codigo, c.version, c.estado_protocolo,
       c.elemento_padre_codigo, c.elemento_codigo, c.elemento_nombre,
       c.visint_activo, c.umbral_propio,
       c.ultimo_editor_contexto,
       u.display_name AS nombre_ultimo_editor,
       c.alcance_usuario, c.actualizado_elemento,
       c.protocolo_id, c.elemento_id, c.punto_id, c.puesto_id
FROM configuraciones c
JOIN point pt ON pt.id = c.punto_id AND pt.instance_country_id = c.instance_country_id
LEFT JOIN company co ON co.id = pt.company_id AND co.instance_country_id = c.instance_country_id
LEFT JOIN service s ON s.id = pt.service_id AND s.instance_country_id = c.instance_country_id
LEFT JOIN client cl ON cl.id = s.client_id AND cl.instance_country_id = c.instance_country_id
LEFT JOIN app_user u ON u.username = c.ultimo_editor_contexto AND u.instance_country_id = c.instance_country_id
ORDER BY co.name NULLS LAST, cl.name NULLS LAST, c.punto_codigo,
         c.puesto_codigo NULLS LAST, c.origen, c.protocolo_codigo NULLS LAST,
         c.elemento_nombre;
