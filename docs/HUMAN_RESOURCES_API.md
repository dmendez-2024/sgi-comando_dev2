# Recurso Humano: contrato de lectura

`GET /api/human-resources?weekStart=YYYY-MM-DD&q=&companyId=&role=&city=&id=&skill=&availability=&page=0&size=50`

Autenticación y roles iguales a Asignaciones. Cada consulta queda limitada al país y a las compañías autorizadas por `AssignmentScopeService`. `weekStart` obligatorio (cualquier día se normaliza al lunes); `page >= 0`, `1 <= size <= 500`. Parámetros inválidos: 400; compañía fuera de alcance: 403. Orden estable por nombre e identificador.

Respuesta: `{weekStart, weekEnd, referenceHours:44, total, page, size, summary:{people,available,idAverage,utilization,unassigned,overloaded}, options:{companies,roles,cities,skills}, items:Person[]}`. Indicadores sobre todos los resultados filtrados, antes de paginar; opciones sobre todo el alcance, antes de filtrar.

Person: `{id,name,identificationNumber,role,companyId,company,corporateEmail,mobilePhone,idScore,assignedHours,scheduledShifts,available,cities,skills:[{code,label,level}],unavailability:[{type,startsAt,endsAt,reason}],transferPending}`.

Se cuentan asignaciones efectivas no eliminadas de planes PUBLISHED/CLOSED, en compañías autorizadas, cuyos turnos intersectan la semana en America/Guayaquil. Las horas se recortan a la semana y cada turno se cuenta una vez por empleado. 44 h es una referencia operativa, no una jornada contractual ni capacidad certificada. Disponible significa menos de 44 h, sin permisos activos que intersecten la semana ni transferencias pendientes; no garantiza compatibilidad de un turno concreto. Ciudad corresponde al punto de asignación, nunca al domicilio.

`q` busca nombre/cédula sin distinguir mayúsculas o acentos; `id`: 9.5, 8.5, 7.5, 6.5 (mínimo) o 0 (menor que 6.5); `availability`: AVAILABLE, UNAVAILABLE, UNASSIGNED, OVERLOADED. `skill` es un código de habilidad con nivel mayor a cero.

`GET /api/human-resources/{employeeId}?weekStart=YYYY-MM-DD`: misma autorización; 404 si no existe, 403 fuera de alcance. Respuesta `{person,history:[{post,startsAt,endsAt,status}]}` con los últimos 12 turnos publicados/cerrados ya iniciados y efectivos, exclusivamente en compañías autorizadas.

No hay fuente local para género, nacimiento, ingreso laboral o cursos. La interfaz informa esta ausencia y no infiere esos datos de timestamps técnicos. Exportación CSV: todas las páginas con los mismos filtros aplicados, máximo 200000 filas y aviso si se alcanza el límite. No es una instantánea transaccional entre peticiones.

## Verificación

- Backend: `powershell -ExecutionPolicy Bypass -File scripts/backend-test.ps1 -Test 'HumanResourcesResourceTest,HumanResourcesPersistenceTest'` (base separada `sgi_comando_test`, fixtures temporales, scheduler y servicios remotos deshabilitados).
- Frontend, dentro de `frontend`: `npm run build`, `npm run test:human-resources`.
- Navegador: iniciar Vite en el puerto 5186 y ejecutar `npm run test:human-resources-browser`. Requiere Playwright; `PLAYWRIGHT_MODULE`, `UI_TEST_BROWSER` y `UI_TEST_URL` permiten usar la instalación del entorno. Usa respuestas controladas para verificar páginas, filtros, CSV completo, ficha y recuperación de errores, sin alterar datos reales.
- El reinicio/reconstrucción del backend y la publicación del frontend quedan sujetos al procedimiento de despliegue del entorno. No hay nuevas migraciones.
