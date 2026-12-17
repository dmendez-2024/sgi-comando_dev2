# Recurso Humano: contrato de lectura

`GET /api/human-resources?weekStart=YYYY-MM-DD&q=&companyId=&role=&city=&id=&skill=&availability=&page=0&size=50`

Autenticación y roles iguales a Asignaciones. Cada consulta queda limitada al país y a las compañías autorizadas por `AssignmentScopeService`. `weekStart` obligatorio (cualquier día se normaliza al lunes); `page >= 0`, `1 <= size <= 500`. Parámetros inválidos: 400; compañía fuera de alcance: 403. Orden estable por nombre e identificador.

Respuesta: `{weekStart, weekEnd, referenceHours:44, total, page, size, summary:{people,available,idAverage,utilization,unassigned,overloaded}, options:{companies,roles,cities,skills}, items:Person[]}`. Indicadores sobre todos los resultados filtrados, antes de paginar; opciones sobre todo el alcance, antes de filtrar.

Person: `{id,name,identificationNumber,role,companyId,company,corporateEmail,mobilePhone,idScore,assignedHours,scheduledShifts,available,cities,skills:[{code,label,level}],unavailability:[{type,startsAt,endsAt,reason}],transferPending}`.

Se cuentan asignaciones efectivas no eliminadas de planes PUBLISHED/CLOSED, en compañías autorizadas, cuyos turnos intersectan la semana en America/Guayaquil. Las horas se recortan a la semana y cada turno se cuenta una vez por empleado. 44 h es una referencia operativa, no una jornada contractual ni capacidad certificada. Disponible significa menos de 44 h, sin permisos activos que intersecten la semana ni transferencias pendientes; no garantiza compatibilidad de un turno concreto. Ciudad corresponde al punto de asignación, nunca al domicilio.

`q` busca nombre/cédula sin distinguir mayúsculas o acentos; `id`: 9.5, 8.5, 7.5, 6.5 (mínimo) o 0 (menor que 6.5); `availability`: AVAILABLE, UNAVAILABLE, UNASSIGNED, OVERLOADED. `skill` es un código de habilidad con nivel mayor a cero.

`GET /api/human-resources/{employeeId}?weekStart=YYYY-MM-DD`: misma autorización; 404 si no existe, 403 fuera de alcance. Respuesta `{person,history:[{post,startsAt,endsAt,status}]}` con los últimos 12 turnos publicados/cerrados ya iniciados y efectivos, exclusivamente en compañías autorizadas.

Exportación CSV: todas las páginas con los mismos filtros aplicados, máximo 200000 filas y aviso si se alcanza el límite. No es una instantánea transaccional entre peticiones.

## Rango de edad y Rango de servicio

V229 agrega `birth_date` y `employment_start_date` como DATE opcionales, sin rellenar datos históricos. `POST /api/v1/inbound/sic-rrhh/employee-events` admite `birth_date` y `employment_start_date` (también `birthDate` y `employmentStartDate`) en formato YYYY-MM-DD. `genero` se persiste sin traducción como código fuente de DHO. Omitirlos o enviar null conserva los valores existentes. Los tres campos participan en la huella idempotente únicamente cuando se proporcionan, preservando reintentos anteriores. Fechas futuras o nacimiento posterior al ingreso devuelven 400. La pareja de fechas persistida también tiene una restricción en BD. La contraparte DHO debe suministrar los valores reales.

La consulta admite `ageFrom`, `ageTo`, `serviceFrom`, `serviceTo` (enteros no negativos opcionales) y `serviceUnit` (DAYS, MONTHS o YEARS; por defecto YEARS). Ambos rangos son independientes, inclusivos y admiten un solo límite. Desde mayor que Hasta, valores negativos/fraccionarios o una unidad desconocida devuelven 400 antes de consultar datos.

Edad: años completos desde `birthDate`. Servicio: días, meses o años completos de calendario desde `employmentStartDate`, sin convertir meses a 30 días ni años a 365. Se usa la fecha actual en America/Guayaquil, independientemente de la semana operativa seleccionada. Personas sin la fecha correspondiente no coinciden con un rango aplicado, pero permanecen visibles si ese rango está vacío. Person agrega `birthDate`, `employmentStartDate`, `ageYears`, `serviceDays`, `serviceMonths`, `serviceYears`; los desconocidos son null. La ficha y el CSV muestran estos valores. Indicadores, paginación y exportación usan los mismos límites aplicados.

Los cursos siguen sin fuente local y se muestran como no disponibles.

## Género

V241 guarda `genero` en `employee_operational_snapshot` como el código que envía DHO, sin traducir. Person agrega `genero` (código recortado, o null si no se recibió) y `options.genders` lista los códigos presentes en el alcance. La consulta admite `gender`: compara con el código guardado sin distinguir mayúsculas ni espacios; vacío no filtra y las personas sin género solo aparecen sin filtro. La pantalla traduce `M` a Masculino y `F` a Femenino (otro código se muestra tal cual) en el filtro, la columna Género, la ficha y la exportación.

## Verificación

- Backend: `powershell -ExecutionPolicy Bypass -File scripts/backend-test.ps1 -Test 'HumanResourcesResourceTest,HumanResourcesPersistenceTest,RrhhEmployeeSyncServiceContractTest'` (base separada `sgi_comando_test`, fixtures temporales, scheduler y servicios remotos deshabilitados). Cubre V228, persistencia y preservación de fechas opcionales, validación de intervalos, unidades completas y compatibilidad de huellas anteriores.
- Frontend, dentro de `frontend`: `npm run build`, `npm run test:human-resources`.
- Navegador: iniciar Vite en el puerto 5186 y ejecutar `npm run test:human-resources-browser`. Requiere Playwright; `PLAYWRIGHT_MODULE`, `UI_TEST_BROWSER` y `UI_TEST_URL` permiten usar la instalación del entorno. Usa respuestas controladas para verificar páginas, filtros, CSV completo, ficha y recuperación de errores, sin alterar datos reales.
- Aplicar V228 mediante Flyway al reconstruir/reiniciar el backend; publicar el frontend con la misma versión. La migración no rellena fechas existentes. La contraparte RRHH debe enviar las fechas para que los colaboradores coincidan con los rangos.
