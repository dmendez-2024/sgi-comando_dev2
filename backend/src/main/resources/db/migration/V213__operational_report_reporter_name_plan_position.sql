-- Novedades creadas desde el CCC (IF13): nombre de quien reporta, posición elegida en el plano ATS y código.
-- reporter_name: el nombre de la sesión de IDENT; las consolas lo usan cuando quien reporta no tiene ficha de
-- empleado (antes mostraban el correo guardado en username).
-- plan_x / plan_y: fracción 0–1 desde la esquina superior izquierda del plano (antes viajaba dentro de la descripción).
-- code: INC-AAAA-NNNNNN con la misma secuencia que los incidentes de Comando (antes la consola mostraba CCC-<id>).
ALTER TABLE operator_operational_report
    ADD COLUMN reporter_name varchar(180),
    ADD COLUMN plan_x double precision CHECK (plan_x IS NULL OR (plan_x >= 0 AND plan_x <= 1)),
    ADD COLUMN plan_y double precision CHECK (plan_y IS NULL OR (plan_y >= 0 AND plan_y <= 1)),
    ADD COLUMN code varchar(40),
    ADD CONSTRAINT operator_operational_report_plan_xy CHECK ((plan_x IS NULL) = (plan_y IS NULL));

CREATE UNIQUE INDEX ux_operator_operational_report_code
    ON operator_operational_report(instance_country_id, code) WHERE code IS NOT NULL;
