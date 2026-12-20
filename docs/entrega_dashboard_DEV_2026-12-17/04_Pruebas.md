# Pruebas automatizadas — entrega 17/12/2026

**Estado: ninguna de estas pruebas se ha ejecutado.** Este entorno no tiene Docker corriendo (se intentó: `docker ps` falla con "cannot connect to the Docker API"). Hay un procedimiento documentado de una sesión anterior para correr `mvn test` contra una base `sgi_comando_test` en un contenedor Maven — requiere levantar Docker Desktop primero.

Para correrlas una vez Docker esté arriba:
```powershell
docker compose -f docker-compose.dev-local.yml up -d postgres minio
```
y luego el contenedor Maven apuntando a `sgi_comando_test` con las variables de entorno documentadas (`QUARKUS_DATASOURCE_JDBC_URL`, `SGI_MINIO_*`, `-DargLine=--add-opens java.base/java.lang=ALL-UNNAMED`).

## Prueba pura (sin base de datos)

**`DashboardResourceWindowTest.java`** — 6 casos sobre `shiftStartAt`/`twoShiftWindow` (la lógica de anclaje de "dos turnos"), verificados a mano, sin tocar Postgres. Debería poder correrse con un `mvn test -Dtest=DashboardResourceWindowTest` normal, sin Docker, en cuanto haya Maven/JDK disponibles.

## Pruebas de integración (requieren Postgres)

Todas en `DashboardCompanyIsolationTest.java`, reutilizando la compañía/punto/puesto aislados que ya trae el archivo (no tocan datos reales de otras compañías):

| Prueba | Qué verifica | Datos | Riesgo conocido |
|---|---|---|---|
| `operationalCoverageRequiresReliefWithinT59ToT120Window` | QA01 (KPI01): T+120 exacto cubre, T+120+1s no | Fechas relativas a `Instant.now()` (turnos recientes) | Bajo — no depende de límites de semana |
| `lateReliefCountsPendingAndExecutedLateThenRisesWithOneMorePending` | QA05 (KPI05): 50%→60% al agregar un pendiente tardío | `Instant.now()` | Ver abajo |
| `lateReliefPctIsLowerWhenTheExtraShiftIsPunctualInstead` | QA05 variante: 50%→40% si el extra es puntual | `Instant.now()` | Ver abajo |
| `supervisionRouteComplianceAddsTheTwoShiftWindowAlongsideTheFullWeekNumber` | KPI08: ventana "dos turnos" junto al número de semana completa | `Instant.now()` | Ver abajo |
| `criticalIncidentsAddTheTwoShiftWindowAlongsideTheFullWeekNumber` | KPI07: mismo patrón que KPI08 | `Instant.now()` | Ver abajo |
| `lateReliefHistogramBucketsDelaysAndAveragesOnlyResolvedCases` | Ejemplo QA de HT/TPR: retrasos 5–61 min → baldes 2,2,2,2,1, TPR≈30.11 | Fechas fijas (`2001-01-02`) | Ninguno — no usa "ahora" |

**Riesgo conocido y aceptado** (las 4 marcadas "Ver abajo"): anclan turnos en `Instant.now()` porque KPI05 ("pendiente tardío") y la ventana de "dos turnos" de KPI07/08 son inherentemente relativas al instante real de corte — no hay forma de probarlas con fechas históricas fijas sin perder lo que prueban. Si la prueba corre en las primeras ~19 horas de la semana (lunes de madrugada/mañana), el turno de "dos turnos" puede caer en la semana anterior y el número de "semana completa" podría no incluirlo. Es el mismo tipo de riesgo que ya acepta `humanFactorUsesCurrentDemandActualEntriesAndEligibleCompanyPersonnel`, una prueba preexistente de este mismo archivo.

## Verificación manual hecha (sin ejecutar código)

Para cada prueba nueva se revisó a mano: balance de paréntesis/llaves del archivo completo, conteo de parámetros posicionales de cada INSERT contra sus placeholders, y — en los casos con aritmética de fechas (QA01, "dos turnos", HT/TPR) — el cálculo completo caso por caso contra la lógica real del endpoint, leída directamente del código fuente. Esto reduce el riesgo de un error de sintaxis o de un desfase obvio, pero **no reemplaza correrlas**: puede haber un supuesto incorrecto sobre el esquema de la base, una restricción de clave foránea no contemplada, o un comportamiento de Hibernate/Postgres que solo se ve en ejecución real.
