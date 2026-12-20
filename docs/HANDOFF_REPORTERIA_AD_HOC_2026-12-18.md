# Handoff · Reportería Ad-Hoc (SGI-REP-001) · 2026-12-18

Contexto completo para que otra IA (u otra sesión) continúe este trabajo sin perder
las decisiones ya tomadas. Todo lo descrito aquí está **implementado y con pruebas
verificadas en Docker contra `sgi_comando_test`**, pero **NADA está comiteado ni
desplegado**: el usuario (Angie/Anggie Reyes, git user `anggie.reyes`) comitea ella
misma — **nunca** hacer `git add`/`git commit` por ella, ni ofrecerlo.

## 0. Repo y entorno

- Repo: `C:\Users\user\Desktop\AJRC\CM-SGI_DEV\sgi-comando_dev`, rama `Areyes`.
- Backend Quarkus/Java. Tests contra Postgres real en Docker (no mocks): ver §6.
- Toda verificación se hizo en **worktrees git aislados** (`git worktree add --detach
  <path> HEAD`, copiando los cambios sin comitear con `git status --porcelain=v1` +
  `cp`, y `git worktree remove --force` al terminar) para no tocar el checkout vivo
  ni otras sesiones concurrentes. Hay worktrees ajenos en `C:/Users/user/.codex/worktrees/*`
  de otra herramienta/sesión — **nunca tocarlos**.

## 1. De dónde sale el trabajo

El usuario compartió un documento de orden de trabajo para el módulo "Reportería
Ad-Hoc" (plantilla `SGI-REP-001-v2.1`). **Ese archivo combinado ya no existe en
`Downloads`** (se llamaba `SGI_Comando_Reporteria_Ad_Hoc_DEV_IA.md`); probablemente
el usuario lo renombró o lo reemplazó. Hoy en `Downloads` existen, en su lugar:

- `SGI-REP-001_Reporteria_Operacional_Automatica_v2.1_METRICAS_SGI_VISINT.md` — la
  **especificación** (catálogo, calendario, plantillas PDF, diccionario D01–D10,
  fórmula NDO M01–M10, PM14, ranking §7, permisos, modelo de datos, UAT). **No**
  contiene el Anexo B.
- `SGI_Comando_Reporteria_Ad_Hoc_Correcciones.md` / `_Actualizado.md` — correcciones
  anteriores, tampoco contienen el Anexo B.
- El **"Anexo B · Respuestas de Dirección sobre Dashboard"** (respuestas 01–10, una
  por tarjeta D01–D10) que se usó para resolver ambigüedades **no está en ningún
  archivo actual de Downloads**; su contenido relevante para lo ya implementado
  queda documentado aquí mismo en §3. Si hace falta releer el documento completo,
  pedirle al usuario el archivo actualizado antes de asumir que el Anexo B sigue
  vigente tal cual.

**Principio de trabajo, aplicado en todo lo hecho**: implementar solo cuando existe
una **fuente de datos real y auditable**; nunca fabricar ceros ni inferir datos
faltantes; ante ambigüedad o falta de confirmación, dejar el valor en `ND` (null) y
documentar la razón en el campo `reason`, o preguntarle al usuario en vez de adivinar.

## 2. Qué se implementó y verificó esta sesión (en orden)

1. **Scheduler**: bug de "version churn" (regeneraba versiones de reporte
   innecesariamente) y gap de clasificación de códigos de turno — ambos corregidos.
2. **M09 (factor humano)** y **M03/M10** (NDO inputs) — proveedores de evidencia
   dedicados (`HumanFactorReportingEvidenceProvider`,
   `PersonnelRotationReportingEvidenceProvider`, más ajustes en
   `LocalReportingEvidenceProvider`/`CompatibilityIndexReportingEvidenceProvider`
   para M01/M02/M04/M06/M07). Confirmado por grep: **M01–M10 todos tienen fuente
   real** en el código actual.
3. **D06 (consignas, embudo)**: `ConsignmentFunnelReportingEvidenceProvider`,
   implementado y verificado.
4. **D07 (incidentes críticos abiertos)** — Anexo B respuesta 07: el cuerpo
   principal decía "stock" pero el Anexo B da fórmula explícita de porcentaje:
   `abiertos al corte / (saldo inicial + incidentes nuevos) × 100`, donde saldo
   inicial = críticos (severidad CRITICAL + alarmas de pánico) ya abiertos al
   **inicio del turno previo**, e incidentes nuevos = generados entre ese inicio y
   el corte (cuenten o no como resueltos después — "nuevos" ≠ "todavía abiertos").
   Turno previo: contrato fijo 07:00–19:00 (DAY) / 19:00–07:00 (NIGHT); en WEEK el
   "día actual" es `period.date().plusDays(6)`. El usuario confirmó explícitamente
   "Cambiar a % (Anexo B)" cuando se le preguntó por el conflicto. M07 (el NDO
   input, con "Puntos activos al corte" como denominador) es independiente y no se
   tocó.
5. **D08 (incumplimiento de ruta de supervisión)** — Anexo B respuesta 08: un punto
   de ruta cuenta como "visitado" si se visitó en el turno actual **o** en la
   ocurrencia inmediatamente previa del mismo `coordination_post` (visitas
   duplicadas no ayudan). El denominador de rutas sigue incluyendo rutas con cero
   evaluaciones (ya era así por diseño). La tarjeta D08 mantiene su propio
   numerador/denominador a **nivel de ruta** (no de punto), pero ahora expone
   también `pointsEvaluated`/`pointsUnfulfilled`/`pointsUnfulfilledPct` como campos
   auxiliares — separar "definición de Dashboard basada en puntos" de la tarjeta
   D08 propiamente dicha fue una decisión de criterio (no re-confirmada
   explícitamente por el usuario más allá de "sí, implementar ya" la ventana
   actual+previo).
6. **D09 (Factor hombre)** y **D10 (Rotación de personal)**: descubrimiento clave
   de esta sesión — aunque M09/M10 (los *inputs* NDO) ya estaban bien
   implementados, las **tarjetas de dashboard** D09/D10 nunca se llenaban
   (quedaban en `ND`/`null` para siempre, porque `fillKnown` nunca las invocaba).
   - D09 (Anexo B #09): mismo corte que M09 (19:00 DAY / 07:00 del día siguiente
     NIGHT). `Disponible` = personal asignado; `Exceso` = `max(0, asignado-FHE)`.
     **`FHT` queda permanentemente `ND`** porque el documento es explícito: no
     existe fuente propia distinta de FHE para el factor humano teórico de
     plantilla — "no etiquetar FHE como FHT". Esto implica que el *report*
     completo de D09 nunca llega a `AVAILABLE` (el gate de completitud exige las
     tres componentes numéricas); es **intencional**, no un bug a corregir.
   - D10 (Anexo B #10): "el PDF D10 expresa eventos" → D10 es el **recuento crudo**
     de `employee_separation_event` en el período (no una tasa; eso es trabajo de
     M10). Dotación promedio (inicio/fin de período vía `company_membership`) se
     expone como campo auxiliar `denominator`, no como el `value`.
   - **Decisión del usuario, vía `AskUserQuestion`**: como una baja de personal no
     tiene atribución Día/Noche real, pero la estructura de tarjetas obliga a vivir
     dentro de `byType.DAY`/`byType.NIGHT`, el usuario eligió **"Mismo valor en
     ambos"**: el mismo total del período se repite en las tarjetas DAY y NIGHT,
     en vez de inventar un reparto o dejar una de las dos en ND.
7. **Ranking nacional de compañías (§7 / §6.4)**: no existía ningún código que
   ordenara las siete compañías — cada una solo tenía su NDO propio. Se agregó
   `ReportingSource.rank(...)`: orden NDO **descendente**, compañías `ND` siempre
   **al final** (nunca se les adjudica 0), desempates en orden exacto **menor tasa
   M01 → menor número de incidentes críticos abiertos M07 → nombre ascendente**.
   El array `ranking` solo se agrega al reporte **nacional** (`companyId==null`);
   el reporte individual de compañía no lo incluye (tal como exige el documento:
   "el reporte individual... no expone el ranking ni los datos de otras compañías").

## 3. Fuente exacta usada para D07/D08/D09/D10 (Anexo B, reconstruido de memoria de
   esta sesión — el archivo original ya no está disponible)

- **D07**: "abiertos al corte / (saldo inicial + incidentes nuevos) × 100". Saldo
  inicial = críticos abiertos al inicio del turno previo. Nuevos = generados desde
  ese inicio hasta el corte, cuenten o no como resueltos ya.
- **D08**: un punto cuenta visitado si se visitó en el turno actual **o** el
  inmediatamente previo de la misma coordinación. "visitas a puntos individuales
  incumplidas ... dividido para todos los puntos en la ruta" se menciona como una
  definición de Dashboard **separada** de la tarjeta D08 propia (el cuerpo
  principal del documento pide explícitamente mantenerlas separadas).
- **D09**: mismo corte que M09. `Exceso = FHE < Personal Asignado` (es decir,
  `max(0, asignado-FHE)`). FHT no tiene fuente propia — queda ND.
- **D10**: "el PDF D10 expresa eventos" — recuento de bajas, no tasa.

Si el usuario trae un documento nuevo/actualizado, **releer el Anexo B real** antes
de asumir que estas reglas siguen vigentes tal cual — esto es una reconstrucción de
memoria de conversación, no una cita literal verificada contra un archivo existente.

## 4. Infraestructura de pruebas (patrón establecido, repetir igual)

```bash
set -a && source .env && set +a
WT=<ruta-al-worktree-aislado>
docker run --rm --network sgi-comando_dev_default \
  -v sgi_comando_m2:/root/.m2 -v "$WT/backend:/workspace" -w /workspace \
  -e QUARKUS_DATASOURCE_JDBC_URL=jdbc:postgresql://postgres:5432/sgi_comando_test \
  -e QUARKUS_DATASOURCE_USERNAME="$POSTGRES_USER" -e QUARKUS_DATASOURCE_PASSWORD="$POSTGRES_PASSWORD" \
  -e SGI_MINIO_SECRET_KEY="$MINIO_ROOT_PASSWORD" -e SGI_MINIO_ACCESS_KEY="$MINIO_ROOT_USER" \
  maven:3.9.11-eclipse-temurin-25 mvn -B -o \
  -DargLine="--add-opens java.base/java.lang=ALL-UNNAMED" \
  -Dtest=<ClasesSeparadasPorComa> test
```

Ejecutar siempre en background (`run_in_background: true`, **sin** `&` al final —
doble backgrounding trunca la salida) y redirigir a un log en `/tmp`.
`SGI_MINIO_SECRET_KEY` no tiene default en `application.properties`: si falta,
Quarkus no arranca.

**Suite de reportería acumulada** (correr junta para confirmar cero regresiones):
`AutomaticReportResourceTest, AutomaticReportingServiceVersionStabilityTest,
HumanFactorReportingEvidenceProviderTest, PersonnelRotationReportingEvidenceProviderTest,
CompatibilityIndexReportingEvidenceProviderTest, ReportingMathTest,
ConsignmentFunnelReportingEvidenceProviderTest, CriticalIncidentsReportingTest,
AbsenceReportingTest, LateReliefReportingTest, SupervisionReportingTest,
HumanFactorAndRotationCardTest, CompanyRankingTest`.

**Estado conocido al cierre de esta sesión: 56/57 verde.** La única falla es
preexistente y **no relacionada** con nada de esta sesión:
`AutomaticReportResourceTest.knownCardsReadActualShiftEventsWithoutTurningMissingSourcesIntoZero`
(fixture obsoleto de "Relevos tardíos", `expected: <1> but was: <0>`).

**Prueba intermitente conocida (no arreglada, fuera de alcance)**:
`ConsignmentFunnelReportingEvidenceProviderTest` y, al menos una vez,
`CriticalIncidentsReportingTest` fallan esporádicamente con
`duplicate key value violates unique constraint
"assignment_plan_instance_country_id_company_id_week_start_key"`. Causa raíz: varios
archivos de prueba comparten una única compañía "SECURITY" preexistente (via `...
limit 1`) en vez de crear una compañía aislada por test, y JUnit5 da una instancia de
clase nueva por método `@Test` (suffix/freshDay independientes), así que dos tests
pueden coincidir en la misma semana ISO para esa compañía compartida. Se confirmó
flaky (pasa limpio si se corre solo). **Fix sistemático posible pero no aplicado**:
el patrón `INSERT ... ON CONFLICT (instance_country_id,company_id,week_start) DO
NOTHING` + `SELECT` para reusar el plan existente, ya usado en
`SupervisionReportingTest.java` (ver ese archivo), podría aplicarse a los demás
archivos que insertan en `assignment_plan` para la compañía compartida.

## 5. Patrones de fixture para pruebas de reportería (para no reinventar)

- **Insumos NDO (M0X) independientes de turnos**: compañía aislada nueva por test
  (`new Company(); ...persist();`) basta — ver
  `HumanFactorReportingEvidenceProviderTest.java` / `PersonnelRotationReportingEvidenceProviderTest.java`.
  Estos proveedores iteran `snapshot.path("companies")` directamente, sin requerir
  turnos.
- **Tarjetas de dashboard (D0X)**: `fillKnown(...)` solo se invoca si `selected` (los
  turnos requeridos de ese tipo DAY/NIGHT para esa compañía) es **no vacío**. Una
  compañía nueva sin ningún `shift_occurrence` se queda en
  `"No hay turnos requeridos clasificados como "+type` y nunca ejercita el código
  de la tarjeta. Por eso `HumanFactorAndRotationCardTest.java` (D09/D10) crea, por
  compañía nueva y aislada: `client` → `service` → `point` → `post` →
  `assignment_plan` → `shift_occurrence` (D12 y N12, ambos tipos) →
  `operational_assignment`, y **luego** las filas propias de D09/D10
  (`dashboard_human_factor_snapshot`/`_workforce_snapshot`,
  `employee_separation_event`/`company_membership`). **Cuidado con la FK**:
  `service.client_id` referencia `client` — crear el `client` primero o falla con
  `fk_service_client`.
- **Ranking (`CompanyRankingTest.java`)**: prueba unitaria **pura**, sin
  `@QuarkusTest`, sin Docker — construye `JsonNode`s a mano y llama
  `ReportingSource.rank(ArrayNode, ArrayNode)` directamente (el método es
  package-private `static`, no `private`, justo para permitir esto). Patrón a
  copiar si se necesita testear otra función de cálculo puro sin pagar el costo de
  levantar Quarkus+Postgres.
- **Flakiness de colección compartida**: `SupervisionReportingTest.java` tiene el
  fix de `ON CONFLICT` para `assignment_plan` — copiarlo si se decide arreglar la
  flakiness general.

## 6. Archivos tocados esta sesión (ninguno comiteado)

Principal:
- `backend/src/main/java/com/cajamarca/sgi/comando/reporting/ReportingSource.java`
  (D07/D08/D09/D10 + `rank`/`m01Rate`/`m07Count`, helper `currentDate`)
- `backend/src/main/java/com/cajamarca/sgi/comando/reporting/HumanFactorReportingEvidenceProvider.java` (nuevo, M09)
- `backend/src/main/java/com/cajamarca/sgi/comando/reporting/PersonnelRotationReportingEvidenceProvider.java` (nuevo, M10)
- `backend/src/main/java/com/cajamarca/sgi/comando/reporting/CompatibilityIndexReportingEvidenceProvider.java` (nuevo)
- `backend/src/main/java/com/cajamarca/sgi/comando/reporting/ConsignmentFunnelReportingEvidenceProvider.java` (nuevo, D06)
- `backend/src/main/java/com/cajamarca/sgi/comando/reporting/LocalReportingEvidenceProvider.java`,
  `AutomaticReportingService.java`, `ReportingPeriod.java` (ajustes varios de esta y sesiones previas)
- `backend/src/main/java/com/cajamarca/sgi/comando/operation/CoverageRestRule.java` (nuevo, no es parte directa de reportería — revisar si es de otra tarea)
- `backend/src/main/java/com/cajamarca/sgi/comando/operation/OperationResource.java`,
  `backend/src/main/java/com/cajamarca/sgi/comando/assignments/AssignmentResource.java`,
  `backend/src/main/java/com/cajamarca/sgi/comando/dashboard/DashboardResource.java` (modificados; no todos de esta sesión — confirmar antes de asumir)

Pruebas:
- `CriticalIncidentsReportingTest.java` (D07, reescrito)
- `SupervisionReportingTest.java` (D08, nuevo)
- `HumanFactorAndRotationCardTest.java` (D09/D10, nuevo)
- `CompanyRankingTest.java` (ranking, nuevo)
- `HumanFactorReportingEvidenceProviderTest.java`, `PersonnelRotationReportingEvidenceProviderTest.java`,
  `CompatibilityIndexReportingEvidenceProviderTest.java`,
  `ConsignmentFunnelReportingEvidenceProviderTest.java`,
  `AutomaticReportingServiceVersionStabilityTest.java` (nuevos, de sesiones previas)
- `AbsenceReportingTest.java`, `LateReliefReportingTest.java` (existentes de sesiones previas, no tocados esta sesión pero parte de la suite de regresión)
- `ReportingMathTest.java` (modificado)
- `backend/src/test/java/com/cajamarca/sgi/comando/operation/CoverageRestRuleTest.java`,
  `OperationResourceTest.java` — de otra tarea, no reportería
- `backend/src/test/java/com/cajamarca/sgi/comando/assignments/ProjectionUtilizationEndToEndTest.java` —
  **de una tarea completamente distinta** (proyección de 56 días), no tocar sin
  entender ese contexto aparte (ver memoria `projection-56-days-rules` si está disponible)

También sin comitear, no relacionados con este módulo: `docs/entrega_dashboard_DEV_2026-12-17/*`,
`.env.example`, `.claude/`, cambios en `frontend/src/pages/Dashboard.tsx` y en
`docs/PREGUNTAS_CONSOLA_REASIGNACION_HORARIOS_2026-12-18.md` — verificar con el
usuario antes de asumir que son de este mismo trabajo.

## 7. Qué queda pendiente / no verificado

Del documento original (según lo recordado, §1-14 + Anexo B):

- **§6.4 NDO nacional/semanal**: la agregación nacional (`national`/`nationalInputs`
  en `capture()`) existe y suma x/d de las 10 dimensiones de las 7 compañías, pero
  **no se re-verificó explícitamente** en esta sesión que cumpla "no promediar las
  notas de turno" para períodos WEEK ni que M07 (stock) se calcule "al último
  corte, sin sumar 14 veces" en el agregado nacional — revisar `capture()` líneas
  ~127-136 contra esa regla si se retoma este punto.
- **§8 Permisos y biblioteca de reportes**: tabla de quién ve qué (Presidencia,
  Gerencia General, Director Nacional, Coordinador de Compañía, Comercial) — no
  verificado si está implementado en el backend/frontend.
- **§9 Modelo de datos y trazabilidad, §10 requisitos gráficos/calidad**: no
  revisados esta sesión.
- **§11 Criterios de aceptación UAT, §7 (antiguo, "Pruebas de aceptación local y
  entrega", REP09/REP10, paquete QA zip)**: explícitamente **deprioritizado** en
  sesiones anteriores — no se ha retomado.
- **§12-13 (decisiones aprobadas / confirmaciones pendientes antes de UAT final)**:
  no revisado si queda algo abierto ahí.
- **D01–D06**: confirmados correctos por inspección de código contra el Anexo B en
  una sesión previa (no se volvió a re-verificar línea por línea esta sesión).
- **Despliegue**: ninguno de los fixes acumulados (scheduler, M01-M10, D01-D10,
  ranking) está comiteado ni desplegado al contenedor
  `sgi-comando_dev-backend-1`. El usuario no ha comiteado nada (regla propia).

## 8. Reglas de colaboración observadas (repetir)

- **Nunca comitear ni ofrecer comitear** — el usuario lo hace.
- Verificar siempre en worktree aislado, nunca sobre el checkout vivo.
- Ante ambigüedad de negocio (no de código), preguntar al usuario con
  `AskUserQuestion` en vez de asumir — así se resolvieron los conflictos D07/D08 y
  la decisión de layout de D10.
- Nunca fabricar datos faltantes como 0; dejar `ND`/`null` con `reason` explicando
  por qué.

## 9. Actualización · sesión posterior del 2026-12-18

Estado de partida: el usuario ya comiteó todo lo de §2 en `e2340d8b Reporteria`, rama `sgiComandoDev`
(ya no `Areyes`). Lo de esta sección está **sin comitear**.

**§6.4 verificado por inspección + pruebas puras nuevas** (`NationalNdoAggregationTest`):
- Nacional: Σx/Σd por dimensión, nunca promedio de notas; un insumo faltante deja la dimensión en ND.
- Semanal: M01/M02/M04 salen de la exposición real de la semana; M05/M06/M08 suman hechos de las tarjetas
  DAY+NIGHT; M07 toma el saldo al corte (`max` de dos lecturas del mismo corte), no se suma 14 veces.
- La agregación nacional se extrajo a `ReportingSource.national(mapper, companies)` (package-private `static`).

**Tres correcciones aplicadas:**
1. **D07 nacional sumaba porcentajes.** `fillCriticalIncidents` marcaba la tarjeta como `aggregation="RATE"` /
   `unit="porcentaje"`; `enrich()` solo recalcula por Σnum/Σden cuando es `"RATIO"`, así que el nacional sumaba
   los % de las siete compañías, el PM14 promediaba porcentajes y el PDF no imprimía el signo `%`. Ahora D07 nace
   como `RATIO`/`%` igual que D02/D03/D06/D08.
2. **Tarjeta nacional heredaba la base de la primera compañía.** En tarjetas de recuento (D01/D04/D05/D10) y D09,
   `numerator`/`denominator` y los auxiliares (`openAtCutoff`, `pointsEvaluated`, `pointsUnfulfilled`,
   `ausenciaDefinitiva`) eran los de la primera compañía copiada; si su denominador era 0 el PDF nacional imprimía
   `N/A`. Ahora se suman (o quedan ND si alguna compañía no los conoce). Lógica extraída a
   `AutomaticReportingService.consolidate(...)`, probada en `ConsolidatedMetricTest`. Informe de una sola compañía:
   sin cambios.
3. **Exposición M01/M02/M04 ignoraba H01.** `LocalReportingEvidenceProvider.shiftPredicate` tenía su propia lista
   de códigos, sin `H01`/`T1`/`T2`, mientras `ReportingPeriod.shiftType` sí los clasifica. En DEV H01 son ~22 400
   turnos requeridos en 30 días (~11 % de los turnos de puesto). Ahora ambos leen `ReportingPeriod.DAY_CODES` /
   `NIGHT_CODES` vía `ReportingPeriod.shiftCodePredicate(...)`.

**Duda de negocio abierta (preguntar al usuario, no asumir):** el comentario de `ReportingPeriod.shiftType` dice
que H01 "se observa siempre 07:00-19:00". En DEV no es cierto: en 30 días hay 1 623 turnos H01 requeridos que
empiezan a las 17:00 o más tarde (1 381 son 19:00→07:00), en 5 de las 7 compañías. Hoy se clasifican como DAY, así
que el informe DAY de esas compañías queda `PENDIENTE` hasta las 07:00 del día siguiente y sus hechos nocturnos
cuentan como diurnos. Opciones: clasificar H01 por hora real de inicio, dejarlo como DAY, o dejarlo sin clasificar
como H02.

**§8 permisos:** verificado por inspección, sin cambios (`ReportingAccess` + `AutomaticReportResource` filtran
listado/detalle/PDF/versiones en backend; coordinador no ve nacional ni semanal; frontend con pestañas Por
Turno/Semanal).

**Pruebas:** suite de §4 + `NationalNdoAggregationTest`, `ConsolidatedMetricTest`, `OperationalReportPdfTest`:
68/70. Las dos fallas son las ya conocidas (fixture obsoleto de `knownCards...`, y clave duplicada en
`assignment_plan`, esta vez en `LateReliefReportingTest`).

**Corrección al diagnóstico de la intermitencia (§4):** no es solo coincidencia de semana ISO. Los fixtures usan
`week_start = day` sobre la compañía SECURITY compartida, con días al azar en ventanas de 4 000 días que se
solapan entre archivos, y **la base de pruebas nunca se limpia** (203 planes sintéticos acumulados). Cada corrida
agrega ~20, así que la probabilidad de choque crece con el tiempo. El `ON CONFLICT DO NOTHING` propuesto antes
**no es seguro aquí**: reutilizar el plan de una corrida vieja deja turnos/asignaciones viejos en el mismo día y
compañía y contamina los conteos. El arreglo correcto es compañía aislada por prueba (patrón de
`HumanFactorAndRotationCardTest`) o limpiar los datos sintéticos antes de cada corrida.
