# V195: tabla de cobertura ya existente

El arranque de SGI Comando en desarrollo fallaba al ejecutar `V195__reporting_coverage_evidence.sql` porque PostgreSQL ya contenía `reporting_coverage_event`, aunque Flyway aún intentaba crearla. El SQL de V195 ahora conserva la tabla y crea únicamente los índices ausentes. No borra ni reemplaza registros.

Antes de desplegar en una base que ya tenga V195 aplicada, revisar `flyway_schema_history`: el cambio de contenido modifica su checksum. El ambiente de desarrollo tiene `quarkus.flyway.repair-at-start=true`; en ambientes donde esté deshabilitado, se requiere el procedimiento oficial de `Flyway repair` después de verificar que la migración aplicada y la tabla existente corresponden a V195. No editar `flyway_schema_history` manualmente.

Comprobaciones después del arranque:

```sql
SELECT installed_rank, version, description, success
FROM flyway_schema_history WHERE version = '195';

SELECT to_regclass('reporting_coverage_event');

SELECT indexname FROM pg_indexes
WHERE tablename = 'reporting_coverage_event'
  AND indexname IN ('ix_reporting_coverage_company_time',
                    'ix_reporting_coverage_shift',
                    'ix_reporting_coverage_assignment');
```

El arranque debe completar V195 con `success=true`, conservar la tabla y mostrar los tres índices. No se pudo ejecutar la migración contra la base del servidor desde este entorno local; la verificación de despliegue sigue pendiente.
