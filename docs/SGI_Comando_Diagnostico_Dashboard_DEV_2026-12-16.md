# SGI Comando — Diagnóstico de Dashboard (validación contra repo actual)

**Fecha:** 16/12/2026 | **Base:** `SGI_Comando_Correcciones_Dashboard_Gerencia_DEV_2026-12-16.md` (Gerencia/Sistemas) contrastado contra el árbol de trabajo actual (`Areyes`, HEAD `dd8ce098`), no contra el ZIP del 16/12.
**Alcance de esta entrega:** solo diagnóstico. No se modificó código. No se ejecutaron las pruebas de integración (requieren Postgres vía docker-compose; se deja pendiente para la fase de implementación, donde sí se ejecutarán y se registrarán resultados).

## 0. Resultado de la validación

Se releyeron íntegros `DashboardResource.java` (1026 líneas), `DashboardSelection.java`, `CriticalIncidentHistory.java`, `Dashboard.tsx`, los fragmentos citados de `OperatorResource.java` (1617–1623) y `AssignmentResource.java` (651–691, 850–857, 1166–1177), y las 6 pruebas de `backend/src/test/java/.../dashboard/`.

**Conclusión:** las referencias de línea y las descripciones técnicas del documento de Gerencia/Sistemas coinciden con el código actual casi exactamente (desfases de 0–1 línea por comentarios). No se encontró ningún caso en que el documento describiera mal el comportamiento real. Se añaden abajo los hallazgos propios no cubiertos por el documento original.

### Hallazgo adicional (no estaba en el documento de origen)

**`DashboardResourceTest.java` líneas 148, 208, 212** — el test de `supervision-route-compliance` verifica los campos JSON `evaluatedRoutes` y `nonCompliantRoutes`, que **no existen** en el record actual:
```java
public record SupervisionRouteCompliance(long missedPointVisits, long expectedPointVisits, Double nonCompliancePct) {}
```
`DashboardEmptyScopeTest.java:26` sí usa el nombre real (`expectedPointVisits()`), confirmando que el record vigente usa `missedPointVisits`/`expectedPointVisits`. Las aserciones de `DashboardResourceTest` sobre estos tres `body(...)` están comparando contra una ruta JSON inexistente (REST Assured devuelve `null`), por lo que ese bloque del test **no puede estar pasando** en CI actualmente — es independiente de cualquier regla de negocio de Gerencia, es un desfase de refactor no corregido. Se corrige como parte de KPI08 (punto inequívoco, no requiere ratificación).

---

## 1. Matriz por KPI — diagnóstico confirmado y plan por archivo

| KPI | Archivo/método (líneas verificadas) | Confirmación | Bloqueo(s) D0x | Prioridad |
|---|---|---|---|---|
| KPI01 Puestos sin cobertura | DR `operationalCoverage` 530–552, `coverageCounts` 560–593 | Confirmado: fallback `or r.post_id=sh.post_id` sin turno/tiempo, sin límite T+120, sin join a `assignment_plan` publicado, cortes actual/previo ambos `now()` | D01, D05 | P1 |
| KPI02 Idoneidad ID | DR `suitability` (bloque ID) 229–252; OR 1617–1623 | Confirmado: `incomingIdScore` se fuerza a `BigDecimal.ZERO` cuando falta snapshot y asignación | D02 | P2 |
| KPI03 Idoneidad IC | DR `suitability` (bloque IC) 253–275; AR `compatibility()` 1166–1177, usado en 691/856 | Confirmado: `compatibility_index` es el valor vigente en la asignación (recalculado con `find()` del snapshot/requisito actuales), no una foto histórica al momento del relevo | D02 | P2 |
| KPI04 Faltos registrados | DR `confirmedAbsences` 639–701 | Confirmado: numerador solo `console_absence_turns` (`status='FINALIZED'`, `absenceMode='EFFECTIVE'`); UI muestra cantidad absoluta, no tasa (`Dashboard.tsx:352`) | D03 | P1 |
| KPI05 Relevos tardíos | DR `metrics` 823–919, CTE `eligible_assignments` 857–877 | Confirmado: corte T−10 correcto; sin límite superior T+120 en el agregado principal; comentario línea 898 confirma exclusión de no-efectuados del numerador | D04, D05 | P1 |
| KPI06 Incumplimiento de consignas | DR `consignmentCompliance` 282–510 (`slotsSql`, `adhocSql`, `accessControlSql`, `patrolSql`) | Confirmado: no existe un quinto/cuarto componente de **Relevos** como obligación propia; solo Consignas configuradas, Ad hoc, Control de acceso y Patrullas | D06 | P1 |
| KPI07 Incidentes críticos | DR `criticalIncidents` 736–755; CIH `during()` | Confirmado: ventana turno = previo+actual ya implementada; `cutoff`/`previousCutoff` ambos `now()`; reconstrucción histórica ya existe (CIH) | D07 | P2 |
| KPI08 Ruta de supervisión | DR `supervisionRouteCompliance` 595–636 | Confirmado: **(a)** no amplía a turno previo+actual en vista turno (a diferencia de KPI07); **(b)** `point_obligations` no agrupa por `point_id` — un punto visitado por más de una ruta/turno en la ventana puede contarse más de una vez, violando "visitas repetidas cuentan una sola vez" | D07 | P1 |
| KPI09 Factor Humano | DR `humanFactor` 48–139, `workforceSnapshot` 147–157, `requiredPersonnelSnapshot` 163–175; UI 99–119, 343–346, 357 | Confirmado: histórico fuerza FHE faltante a `BigDecimal.ZERO` (línea 63); backend no retorna N/A por filtro cliente (lo oculta el frontend, `humanFactorEvaluable=!clientId&&...`); UI conserva etiqueta "FHT" en `cardComparison`/`cardComparisonTitle` pese a que el indicador es FHE | — (sin D0x específico, ver nota) | P2 |
| KPI10 Rotación | DR `personnelRotation` 925–989, `rotationCompanies` 991–1005 | Confirmado: sin filtro de unidad "Seguridad Física"; universo es toda `company_membership` PRIMARY de las compañías en alcance | D08 | P2 |
| KPI11/12 | Sin cambios | Stand-by confirmado, sin fórmulas activas | — | No intervenir |

Reglas transversales (sección 3 del documento) confirmadas en el código: zona `America/Guayaquil` (`OPERATING_ZONE`), semana lunes–lunes y turno 12h a las 07:00/19:00 (`DashboardSelection`), `percentage()` redondea solo para mostrar, `N/A` cuando denominador es 0 (`percentage()` retorna `null`).

---

## 2. Puntos inequívocos (implementables sin ratificación de Gerencia)

Estos no dependen de ninguna decisión D01–D10; son correcciones de lógica frente a reglas **ya fijadas** por Gerencia en el Word:

1. **KPI01** — eliminar el fallback `or r.post_id=sh.post_id` sin acotar turno/tiempo; usar turno exacto o fallback legado inequívoco (`shift_occurrence_id is null` + mismo puesto + `planned_at=T`); mantener límite inferior T−59 (ya existe) **sin** agregar el límite superior T+120 todavía — ese límite exacto depende de D05 (el documento no autoriza fijarlo unilateralmente, solo corregir el fallback indebido).
2. **KPI04** — exponer la tasa (`confirmedAbsences/assignedAgentShifts`) en la UI además de la cantidad absoluta (el backend ya calcula ambos valores en `ConfirmedAbsences`); no toca el momento de corte de "falto" (eso es D03).
3. **KPI06** — nada que tocar sin resolver D06 primero (el único punto "seguro" — exponer componentes por tipo — ya se calcula internamente pero no se expone; se puede exponer el desglose sin decidir la regla de Relevos).
4. **KPI08** — corregir el test roto (`evaluatedRoutes`/`nonCompliantRoutes` → `missedPointVisits`/`expectedPointVisits`); agrupar `point_obligations` por `point_id` para que una visita repetida no sume dos veces (regla ya fijada por Gerencia: "visitas repetidas cuentan una sola vez"). La ampliación a turno previo+actual depende de D07.
5. **KPI09** — dejar de forzar `BigDecimal.ZERO` cuando el snapshot histórico de FHE falta; devolver `available=false` (N/A) igual que ya hace `unavailableHumanFactor` para la ventana futura. Devolver N/A también en backend cuando hay filtro de cliente (regla ya fijada: "Filtro cliente => N/A"), en vez de dejar que solo el frontend lo oculte. Quitar la etiqueta residual "FHT" y usar "FHE" en `cardComparison`/`cardComparisonTitle`.
6. **KPI02** — dejar de forzar `BigDecimal.ZERO` en `incomingIdScore` cuando no hay snapshot ni asignación con ID; esto es un caso de "ausencia de dato" que la regla transversal (sección 3) prohíbe convertir en cero. (La política completa de históricos sin ID sigue bloqueada por D02; este punto puntual — no inventar un cero — ya está cubierto por la regla transversal vigente, no por D02.)

## 3. Bloqueos registrados (no se deciden aquí)

D01 a D10, tal como están en el documento de Gerencia/Sistemas (sección 5), se mantienen abiertos sin resolución unilateral. En particular, para KPI05 (D04) no se elige entre "% efectuados" y "% tardíos" como valor principal, y para KPI01/KPI05 (D05) no se fija el límite superior exacto T+120 en las consultas SQL hasta su ratificación.

## 4. Implementación de los puntos inequívocos (16/12/2026)

Se implementaron KPI01, KPI02, KPI04, KPI08 y KPI09 de la sección 2. **KPI06 quedó explícitamente excluido** por instrucción directa (no se toca nada de `consignmentCompliance` hasta resolver D06).

| Archivo | Cambio |
|---|---|
| `DashboardResource.java` | KPI01: elimina el fallback `or r.post_id=sh.post_id` en `coverageCounts`. KPI02: `idSql` de `suitability()` ya no convierte ID ausente en 0 (`FILTER`/`HAVING` excluye relevos sin ID evaluable). KPI04: `ConfirmedAbsences` gana `confirmedAbsenceRatePct` (tasa calculada con `percentage()`). KPI08: `supervisionRouteCompliance` agrupa `point_obligations` por `point_id` (visitas repetidas cuentan una vez). KPI09: `humanFactor()` retorna N/A (`unavailableHumanFactor`) cuando `clientId!=null` y cuando el snapshot histórico de FHE falta, en vez de forzar cero. |
| `OperatorResource.java` | KPI02: ya no fuerza `incomingIdScore` a `BigDecimal.ZERO` cuando no hay snapshot ni asignación con ID; se persiste `null` en `relief_event.incoming_id_score` (columna ya nullable, migración V237). |
| `Dashboard.tsx` | KPI04: la nota de la tarjeta "Faltos" ahora expone la tasa y sus componentes. KPI09: etiqueta residual "FHT" → "FHE" en `cardComparison`/`cardComparisonTitle`. Se añadió `confirmedAbsenceRatePct` al tipo `ConfirmedAbsences`. |
| `DashboardResourceTest.java` | Corrige las aserciones de `supervision-route-compliance` que verificaban campos JSON inexistentes (`evaluatedRoutes`/`nonCompliantRoutes` → `expectedPointVisits`/`missedPointVisits`), hallazgo documentado en la sección 0. |
| `DashboardCompanyIsolationTest.java` | **Segundo hallazgo de prueba desactualizada, detectado durante la implementación de KPI09**: el test de `human-factor` verificaba un campo `availablePersonnel` que no existe en el record `HumanFactor` (el campo real es `assignedPersonnel`); no hay ninguna otra referencia a `availablePersonnel` en el repo. Se corrige el nombre y se actualizan las dos aserciones con `clientId` para esperar `available:false` (antes esperaban un resultado numérico, contradiciendo la regla de Gerencia "Filtro cliente => N/A"). |

**No ejecutado en esta sesión:** el entorno no tiene Maven/JDK moderno ni Postgres disponibles (no hay `mvnw`, `mvn` no está instalado; el build de Quarkus requiere ambos), por lo que no se compiló ni se corrió la suite de backend. Se revisó manualmente cada cambio (balance de paréntesis/llaves, trazado de cada condición SQL contra los fixtures de los tests tocados) pero **esto no reemplaza una ejecución real**. Antes de dar por cerrado cualquier punto, falta: `mvn test` (o el pipeline de CI) sobre `backend`, y una revisión visual del Dashboard en un entorno con datos (tarjetas Faltos y Factor Humano, y el caso N/A por cliente).

## 5. Próximo paso

Pendiente: ejecutar la suite real de backend (Postgres vía `docker-compose.dev-local.yml` + `mvn test`) y registrar resultado antes de declarar los 5 puntos como corregidos. KPI06 y los bloqueos D01–D10 de la sección 3 siguen abiertos, sin decidir.

## 6. Continuación (17/12/2026)

Trabajo posterior, sobre KPI05/07/08 y HT, más allá de los puntos inequívocos de la sección 2.

### 6.1 TPR ("Relevos tardíos")

Definido reutilizando el mismo "caso de relevo" del Historial de Consola (`ConsoleCaseResource.reliefStages`): apertura en T−10 (entra a "Tardío"), resolución efectiva al quedar "Efectuado". Solo cuenta sobre casos resueltos (abiertos quedan fuera del promedio, no provocan N/A si hay al menos uno resuelto). Implementado como campo `tprMinutes` del nuevo endpoint `/api/dashboard/late-relief-histogram` (`DashboardResource.java`), reutilizando exactamente el CTE `late_executions` ya existente para el histograma HT. Cableado en `Dashboard.tsx` (botón TPR de la tarjeta "Relevos tardíos").

**Sigue sin definir:** TPR para la tarjeta "Faltos" — no existe un campo `resolved_at` (o equivalente) en `incident_notification` que sirva de "resolución" limpia; no se inventó uno.

### 6.2 KPI07/KPI08 — regla "dos turnos" (sección 3, regla 5)

El Word exige lectura de 24h/dos turnos. En vista turno ya estaba resuelto (turno seleccionado + inmediatamente anterior). En vista semana no hay criterio ratificado por Gerencia; se implementó **PROVISIONALMENTE**, anclando en el turno vigente al instante de corte (`now`, acotado al fin de semana si la semana ya pasó) más el inmediatamente anterior — helper `twoShiftWindow`/`shiftStartAt` en `DashboardResource.java`.

Decisión de diseño explícita: el número de dos turnos se muestra **sumado y rotulado junto al de la semana completa, nunca en su lugar** (campos nuevos `twoShiftReportedCriticalIncidents`/`twoShiftOpenReportedCriticalIncidents`/`twoShiftWindowFrom`/`twoShiftWindowTo` en KPI07, análogos en KPI08), con el intervalo real y el delta contra la semana completa (`twoShiftNote` en `Dashboard.tsx`). Esto evita cambiar en silencio un número que Gerencia ya conoce.

### 6.3 Auditoría SQL independiente

`docs/sql/AUDITORIA_DASHBOARD_DEV_KPI01_05_08.sql`: consultas de reconciliación para KPI01, KPI05, KPI07 (solo estado actual — no cubre el "reportado en el período" histórico vía SCD, ver 6.5), KPI08 (ventana dos turnos) y HT/TPR, cada una escrita con un mecanismo deliberadamente distinto al de la app (`LATERAL JOIN` en vez de `EXISTS`, `row_number()` en vez de `DISTINCT ON`, consultas directas a las tablas fuente en vez de la tabla derivada), para que una coincidencia sea evidencia real y no una tautología.

### 6.4 Pruebas JUnit nuevas

Todas en `backend/src/test/java/com/cajamarca/sgi/comando/dashboard/`, sin ejecutar (mismo bloqueo de entorno que la sección 4: no hay Maven/Postgres disponibles en esta sesión para correr `mvn test`).

- **`DashboardResourceWindowTest.java`** (nuevo archivo): prueba pura, sin base de datos, de `twoShiftWindow`/`shiftStartAt` (aflojados de `private` a paquete-privado para poder probarlos) — 6 casos verificados a mano: límite exacto 07:00/19:00, cruce de medianoche, corte dentro de la semana, corte después de que la semana terminó.
- **`DashboardCompanyIsolationTest.java`** (ampliado, reutilizando su compañía/post ya aislados de otros datos reales):
  - `operationalCoverageRequiresReliefWithinT59ToT120Window` (QA01, KPI01): T+120 exacto cubre, T+120+1s no.
  - `lateReliefCountsPendingAndExecutedLateThenRisesWithOneMorePending` y `lateReliefPctIsLowerWhenTheExtraShiftIsPunctualInstead` (QA05, KPI05): progresión 50%→60% y 50%→40%, usando turnos anclados en `Instant.now()` (única forma de ejercitar "pendiente tardío" en vivo).
  - `supervisionRouteComplianceAddsTheTwoShiftWindowAlongsideTheFullWeekNumber` (KPI08): ventana de dos turnos junto al número de semana completa, con una visita faltante y luego registrada.
  - `criticalIncidentsAddTheTwoShiftWindowAlongsideTheFullWeekNumber` (KPI07): mismo patrón que KPI08, usando el pánico abierto del fixture base como línea base y un incidente crítico con `occurred_at` dentro de la ventana.
  - `lateReliefHistogramBucketsDelaysAndAveragesOnlyResolvedCases` (QA de HT/TPR): codifica el ejemplo exacto del documento (retrasos 5–61 min → baldes 2,2,2,2,1, TPR≈30.11) con fechas históricas fijas (sin riesgo de "ahora").

**Riesgo conocido y aceptado:** las pruebas de KPI05/07/08 anclan turnos en `Instant.now()` (necesario: dependen del instante de corte real). Si la prueba corre en los primeros ~19h de la semana (lunes de madrugada/mañana), el turno de dos turnos puede caer en la semana anterior y el conteo de "semana completa" podría no incluirlo — mismo tipo de riesgo ya aceptado en pruebas preexistentes de este archivo (p. ej. `humanFactorUsesCurrentDemandActualEntriesAndEligibleCompanyPersonnel`).

### 6.5 Pendiente

- KPI07 "reportado en el período" (ventana histórica vía SCD, `CriticalIncidentHistory.during()` con `from`/`to` distintos de "ahora") — no auditado ni probado; la reconstrucción punto-en-el-tiempo se consideró demasiado compleja para reproducir de forma independiente sin poder ejecutar nada.
- TPR para "Faltos" — sigue sin definición (falta dato fuente).
- Ejecutar toda la suite (`mvn test` contra `sgi_comando_test`, Docker) y registrar resultados reales — sigue siendo el paso que falta antes de dar cualquiera de estos puntos por cerrado.
- El paquete de entrega de la sección 7 del documento de Gerencia (`01_Resumen_Gerencia.md`, `02_Conciliacion_DEV.csv`, `03_SQL/`, `04_Pruebas.md`, `05_Evidencias/`, `06_Cambios.patch`) no se armó; el SQL de auditoría vive por ahora en `docs/sql/`, no en una carpeta `03_SQL/`.
