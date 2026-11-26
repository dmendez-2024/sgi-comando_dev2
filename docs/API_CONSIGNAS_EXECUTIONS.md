# Consulta coordinada de Consignas

Contrato: `GET /api/consignments/executions`. Autenticación y roles de la bandeja de Consignas; tenant y compañías autorizadas se resuelven en backend.

Parámetros: `dateFrom` y `dateTo` obligatorios (`YYYY-MM-DD`, extremos incluidos en America/Guayaquil, máximo un año); `page` desde cero (predeterminado 0), `size` de 1 a 100 (predeterminado 20); filtros opcionales `query`, `company`, `client`, `city`, `point`, `post`, `responsible`, `type` (ALL/RELIEF/PATROL/ADHOC), `status` (ALL/IN_PROGRESS/COMPLETED/OVERDUE/PENDING/CRITICAL). Los catálogos conservan los nombres exactos de la pantalla existente; vacío y ALL desactivan el filtro.

Respuesta: `{items:[{source,data}],total,page,size}`. `source` es REVIEW, COMPLIANCE, PATROL, RELIEF o CLOSURE; `data` conserva los campos de la fuente para el detalle existente. Orden: fecha principal descendente y luego identificador compuesto ascendente. El total y la página se calculan en una sola sentencia SQL. Una página fuera del rango devuelve items vacío y el total real.

`GET /api/consignments/executions/export` recibe los mismos filtros y devuelve todos los elementos `{source,data}` en el mismo orden, sin tope de listado, para generar el CSV en el navegador.

`GET /api/consignments/executions/summary` devuelve `{metrics,postsWithRecords,catalog}` sobre todo el alcance autorizado, sin fechas ni filtros de tabla. catalog contiene combinaciones distintas de compañía, cliente, ciudad, punto, puesto y responsable para los filtros dependientes. `GET /api/consignments/executions/item/{id}` recupera un registro autorizado por identificador compuesto (los prefijos existentes de la interfaz).

Fechas principales: COALESCE(executed_at,received_at) para relevos; confirmed_at para cierres; submitted_at para propuestas pendientes; COALESCE(executed_at,confirmed_at) para cumplimientos CUMPLIDA; started_at para patrullas. No se seleccionan intervalos solo por cruzar el período.

400: fechas, enum o paginación inválidos. 401/403: autenticación o rol. 404: detalle fuera del alcance o inexistente. Un error de base de datos invalida toda la respuesta: no se devuelve un total parcial. La exportación materializa el resultado filtrado; revisar memoria antes de habilitar rangos con volúmenes excepcionales.

## Costo y despliegue

V187 añade la vista e índices por tenant/fecha para patrullas, cierres y cumplimientos (expresión COALESCE, parcial para CUMPLIDA), además de índices por fecha de ejecución/recepción para relevos. Se conserva el índice de propuestas por tenant/estado/envío. El conteo materializa solo identificadores y fechas; los datos de evidencias y los eventos de patrulla se recuperan para la página elegida. El resumen proyecta únicamente campos de clasificación y catálogo, sin inventarios ni evidencias.

Los conteos exactos, los catálogos y las tarjetas aún requieren recorrer todos los registros candidatos del alcance. En relevos, la fecha principal combina dos tablas, por lo que no equivale a una sola expresión indexada. No se acredita rendimiento con volúmenes de producción: los índices deben contrastarse con EXPLAIN ANALYZE en ese entorno antes de ajustar capacidad. No se introduce un tope silencioso para reducir el costo.

Desplegar backend y frontend juntos, aplicando V187 con Flyway antes de atender las nuevas consultas. Se mantienen los endpoints anteriores para sus otros consumidores.

## Verificación local — 25 de noviembre de 2026

- PostgreSQL 17/JDK 25 en una base nueva y aislada: cadena Flyway hasta V187 correcta; nueve pruebas de backend correctas (`ConsignmentExecutionDatabaseTest` y `ConsignmentReliefResourceTest`). Se incluyen 560 relevos, las cinco fuentes, orden/páginas sin duplicados, exportación, fechas principales y respaldos, alcance, validación y permisos HTTP.
- Cuatro pruebas de Chromium con respuestas simuladas: páginas/tamaño y filtros aplicados, CSV completo, KPI independientes, error de consulta sin total ficticio, detalle fuera de página y límite anual, incluido año bisiesto. Ejecutable con `npm run test:consignas-pagination` y Vite en 5174 (admite `UI_TEST_URL`, `PLAYWRIGHT_MODULE`, `UI_TEST_BROWSER`).
- `npm run build` y `git diff --check` correctos. Persiste la advertencia de Vite sobre chunks grandes.
- La base compartida de pruebas tenía historial Flyway inconsistente en V133; no se corrigió ese historial como parte de Consignas. No se acredita una evaluación de la diferencia real de 58 registros ni rendimiento con datos productivos.
