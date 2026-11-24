-- Reemplace este UUID por la instance_country_id donde cargará el catálogo.
-- El script es idempotente: puede ejecutarse nuevamente para actualizar códigos, orden o estado.
DO $catalog$
DECLARE
    v_instance_country_id uuid := '398233d2-293a-4709-ac30-b74c4269e22d';
BEGIN
    IF v_instance_country_id = '00000000-0000-0000-0000-000000000000'::uuid THEN
        RAISE EXCEPTION 'Reemplace v_instance_country_id antes de ejecutar el script.';
    END IF;

    INSERT INTO incident_category_catalog
        (id, instance_country_id, system_key, name, code, display_order, active)
    VALUES
        (gen_random_uuid(), v_instance_country_id, 'SERVICE', 'Servicio', 147, 1, true),
        (gen_random_uuid(), v_instance_country_id, 'SECURITY', 'Seguridad', 181, 2, true),
        (gen_random_uuid(), v_instance_country_id, 'ADMINISTRATIVE', 'Administrativo', 224, 3, true)
    ON CONFLICT (instance_country_id, system_key) DO UPDATE
       SET name = EXCLUDED.name,
           code = EXCLUDED.code,
           display_order = EXCLUDED.display_order,
           active = EXCLUDED.active,
           updated_at = current_timestamp;

    INSERT INTO incident_subcategory_catalog
        (id, instance_country_id, category_id, name, code, display_order, active)
    SELECT gen_random_uuid(), v_instance_country_id, category.id,
           source.name, source.code, source.display_order, true
      FROM (VALUES
        ('SERVICE', 'Asistencia y Puntualidad', 148, 1),
        ('SERVICE', 'Presentación Personal', 149, 2),
        ('SERVICE', 'Disciplina', 150, 3),
        ('SERVICE', 'Cumplimiento Operativo', 151, 4),
        ('SERVICE', 'Competencia Profesional', 152, 5),
        ('SERVICE', 'Atención al Cliente', 153, 6),
        ('SECURITY', 'Delitos', 182, 1),
        ('SECURITY', 'Accesos No Autorizados', 183, 2),
        ('SECURITY', 'Emergencias Médicas', 184, 3),
        ('SECURITY', 'Incendios y Riesgos', 185, 4),
        ('SECURITY', 'Seguridad Física', 186, 5),
        ('SECURITY', 'Desastres Naturales', 187, 6),
        ('SECURITY', 'Riesgos Operacionales', 188, 7),
        ('SECURITY', 'Infraestructura', 189, 8),
        ('ADMINISTRATIVE', 'Talento Humano', 225, 1),
        ('ADMINISTRATIVE', 'Logística MARE', NULL, 2),
        ('ADMINISTRATIVE', 'Logística Vehículos', 226, 3),
        ('ADMINISTRATIVE', 'Tecnología', 228, 4),
        ('ADMINISTRATIVE', 'Documentacion', 229, 5),
        ('ADMINISTRATIVE', 'Comercial', 230, 6)
      ) AS source(category_key, name, code, display_order)
      JOIN incident_category_catalog category
        ON category.instance_country_id = v_instance_country_id
       AND category.system_key = source.category_key
    ON CONFLICT (instance_country_id, category_id, name) DO UPDATE
       SET code = EXCLUDED.code,
           display_order = EXCLUDED.display_order,
           active = EXCLUDED.active,
           updated_at = current_timestamp;

    INSERT INTO incident_type_catalog
        (id, instance_country_id, subcategory_id, name, code, display_order, active)
    SELECT gen_random_uuid(), v_instance_country_id, subcategory.id,
           source.name, source.code, source.display_order, true
      FROM (VALUES
        ('SERVICE', 'Asistencia y Puntualidad', 'Relevo tardío', 157, 1),
        ('SERVICE', 'Asistencia y Puntualidad', 'Inasistencia programada', NULL, 2),
        ('SERVICE', 'Asistencia y Puntualidad', 'Inasistencia efectiva', NULL, 3),
        ('SERVICE', 'Asistencia y Puntualidad', 'Abandono del puesto', 156, 4),
        ('SERVICE', 'Presentación Personal', 'Mala higiene', 160, 1),
        ('SERVICE', 'Presentación Personal', 'Uniforme incompleto', 158, 2),
        ('SERVICE', 'Presentación Personal', 'Uniforme deteriorado', 159, 3),
        ('SERVICE', 'Presentación Personal', 'Equipamiento incompleto', 161, 4),
        ('SERVICE', 'Disciplina', 'Distracción general', 162, 1),
        ('SERVICE', 'Disciplina', 'Uso indebido de celular', 163, 2),
        ('SERVICE', 'Disciplina', 'Conducta inapropiada', 164, 3),
        ('SERVICE', 'Disciplina', 'Dormido en puesto', 165, 4),
        ('SERVICE', 'Disciplina', 'Consumo de alcohol o drogas', 166, 5),
        ('SERVICE', 'Cumplimiento Operativo', 'Patrulla incompleta', 167, 1),
        ('SERVICE', 'Cumplimiento Operativo', 'Patrulla no ejecutada', 168, 2),
        ('SERVICE', 'Cumplimiento Operativo', 'Bitácora incompleta', 169, 3),
        ('SERVICE', 'Cumplimiento Operativo', 'Control de acceso incorrecto', 170, 4),
        ('SERVICE', 'Cumplimiento Operativo', 'Falta de registro de novedades', 171, 5),
        ('SERVICE', 'Cumplimiento Operativo', 'Falta de notificación / comunicación', 172, 6),
        ('SERVICE', 'Cumplimiento Operativo', 'Falta de cumplimiento de consignas', 176, 7),
        ('SERVICE', 'Competencia Profesional', 'Error operativo', 174, 1),
        ('SERVICE', 'Competencia Profesional', 'Uso incorrecto del equipo', 175, 2),
        ('SERVICE', 'Competencia Profesional', 'Desconocimiento del procedimiento', 173, 3),
        ('SERVICE', 'Atención al Cliente', 'Mala atención', 177, 1),
        ('SERVICE', 'Atención al Cliente', 'Falta de cortesía', 178, 2),
        ('SERVICE', 'Atención al Cliente', 'Queja del cliente', 179, 3),
        ('SERVICE', 'Atención al Cliente', 'Comunicación deficiente', 180, 4),
        ('SECURITY', 'Delitos', 'Robo', 190, 1),
        ('SECURITY', 'Delitos', 'Hurto', 191, 2),
        ('SECURITY', 'Delitos', 'Asalto', 192, 3),
        ('SECURITY', 'Delitos', 'Fraude', 193, 4),
        ('SECURITY', 'Delitos', 'Vandalismo', 194, 5),
        ('SECURITY', 'Delitos', 'Daño a la propiedad', 195, 6),
        ('SECURITY', 'Accesos No Autorizados', 'Intrusión', 196, 1),
        ('SECURITY', 'Accesos No Autorizados', 'Persona sospechosa', 197, 2),
        ('SECURITY', 'Accesos No Autorizados', 'Suplantación', 198, 3),
        ('SECURITY', 'Accesos No Autorizados', 'Violación del perímetro', 199, 4),
        ('SECURITY', 'Emergencias Médicas', 'Accidente', 200, 1),
        ('SECURITY', 'Emergencias Médicas', 'Desmayo', 201, 2),
        ('SECURITY', 'Emergencias Médicas', 'Lesión', 202, 3),
        ('SECURITY', 'Emergencias Médicas', 'Muerte', 203, 4),
        ('SECURITY', 'Emergencias Médicas', 'Enfermedad súbita', 204, 5),
        ('SECURITY', 'Incendios y Riesgos', 'Incendio', 205, 1),
        ('SECURITY', 'Incendios y Riesgos', 'Conato', 206, 2),
        ('SECURITY', 'Incendios y Riesgos', 'Fuga de gas', 207, 3),
        ('SECURITY', 'Incendios y Riesgos', 'Derrame químico', 208, 4),
        ('SECURITY', 'Incendios y Riesgos', 'Explosión', 209, 5),
        ('SECURITY', 'Seguridad Física', 'Violencia', 210, 1),
        ('SECURITY', 'Seguridad Física', 'Pelea', 211, 2),
        ('SECURITY', 'Seguridad Física', 'Amenaza', 212, 3),
        ('SECURITY', 'Seguridad Física', 'Agresión', 213, 4),
        ('SECURITY', 'Seguridad Física', 'Arma encontrada', 214, 5),
        ('SECURITY', 'Seguridad Física', 'Objeto sospechoso', 215, 6),
        ('SECURITY', 'Desastres Naturales', 'Inundación', 216, 1),
        ('SECURITY', 'Desastres Naturales', 'Sismo', 217, 2),
        ('SECURITY', 'Desastres Naturales', 'Tormenta', 218, 3),
        ('SECURITY', 'Desastres Naturales', 'Deslizamiento', 219, 4),
        ('SECURITY', 'Riesgos Operacionales', 'Fallas en Seguridad Electronica', 220, 1),
        ('SECURITY', 'Riesgos Operacionales', 'Vulnerabilidad detectada', 221, 2),
        ('SECURITY', 'Infraestructura', 'Daño en Puesto de Trabajo', 222, 1),
        ('SECURITY', 'Infraestructura', 'Daño Fuera de Puesto de Trabajo', 223, 2),
        ('ADMINISTRATIVE', 'Talento Humano', 'Vacaciones pendientes', 231, 1),
        ('ADMINISTRATIVE', 'Talento Humano', 'Descanso incumplido', 232, 2),
        ('ADMINISTRATIVE', 'Talento Humano', 'Nómina', 233, 3),
        ('ADMINISTRATIVE', 'Talento Humano', 'Horas extras', 234, 4),
        ('ADMINISTRATIVE', 'Talento Humano', 'Contrato', 235, 5),
        ('ADMINISTRATIVE', 'Talento Humano', 'Documentación', 236, 6),
        ('ADMINISTRATIVE', 'Logística MARE', 'Uniformes', NULL, 1),
        ('ADMINISTRATIVE', 'Logística MARE', 'Equipamiento', NULL, 2),
        ('ADMINISTRATIVE', 'Logística MARE', 'Radios', NULL, 3),
        ('ADMINISTRATIVE', 'Logística MARE', 'Linternas', NULL, 4),
        ('ADMINISTRATIVE', 'Logística MARE', 'Armas', NULL, 5),
        ('ADMINISTRATIVE', 'Logística MARE', 'Municiones', NULL, 6),
        ('ADMINISTRATIVE', 'Logística Vehículos', 'Moto fuera de servicio', NULL, 1),
        ('ADMINISTRATIVE', 'Logística Vehículos', 'Vehículo averiado', NULL, 2),
        ('ADMINISTRATIVE', 'Logística Vehículos', 'Mantenimiento pendiente', NULL, 3),
        ('ADMINISTRATIVE', 'Logística Vehículos', 'Accidente vehicular', NULL, 4),
        ('ADMINISTRATIVE', 'Tecnología', 'Aplicación caída', 247, 1),
        ('ADMINISTRATIVE', 'Tecnología', 'Error del SGI', 248, 2),
        ('ADMINISTRATIVE', 'Tecnología', 'Problema GPS', 249, 3),
        ('ADMINISTRATIVE', 'Tecnología', 'Internet', 250, 4),
        ('ADMINISTRATIVE', 'Tecnología', 'Equipo móvil', 251, 5),
        ('ADMINISTRATIVE', 'Documentacion', 'Permiso vencido', 252, 1),
        ('ADMINISTRATIVE', 'Documentacion', 'Licencia', 253, 2),
        ('ADMINISTRATIVE', 'Documentacion', 'Auditoría', 254, 3),
        ('ADMINISTRATIVE', 'Documentacion', 'Hallazgo de inspección', 255, 4),
        ('ADMINISTRATIVE', 'Comercial', 'Solicitud del cliente', 256, 1),
        ('ADMINISTRATIVE', 'Comercial', 'Cambio de servicio', 257, 2),
        ('ADMINISTRATIVE', 'Comercial', 'Facturación', 258, 3),
        ('ADMINISTRATIVE', 'Comercial', 'Reclamo administrativo', 259, 4)
      ) AS source(category_key, subcategory_name, name, code, display_order)
      JOIN incident_category_catalog category
        ON category.instance_country_id = v_instance_country_id
       AND category.system_key = source.category_key
      JOIN incident_subcategory_catalog subcategory
        ON subcategory.instance_country_id = v_instance_country_id
       AND subcategory.category_id = category.id
       AND subcategory.name = source.subcategory_name
    ON CONFLICT (instance_country_id, subcategory_id, name) DO UPDATE
       SET code = EXCLUDED.code,
           display_order = EXCLUDED.display_order,
           active = EXCLUDED.active,
           updated_at = current_timestamp;

    INSERT INTO incident_severity_catalog
        (id, instance_country_id, system_key, name, code, display_order, active)
    VALUES
        (gen_random_uuid(), v_instance_country_id, 'INFORMATIVE', 'Informativo', 7, 1, true),
        (gen_random_uuid(), v_instance_country_id, 'MINOR', 'Menor', 8, 2, true),
        (gen_random_uuid(), v_instance_country_id, 'MODERATE', 'Moderado', 9, 3, true),
        (gen_random_uuid(), v_instance_country_id, 'MAJOR', 'Mayor', 10, 4, true),
        (gen_random_uuid(), v_instance_country_id, 'CRITICAL', 'Crítico', 11, 5, true)
    ON CONFLICT (instance_country_id, system_key) DO UPDATE
       SET name = EXCLUDED.name,
           code = EXCLUDED.code,
           display_order = EXCLUDED.display_order,
           active = EXCLUDED.active,
           updated_at = current_timestamp;
END
$catalog$;
