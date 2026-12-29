# Indicadores del Dashboard de Seguridad Física

Reglas vigentes de las 12 tarjetas, según `DashboardResource`, `CriticalIncidentHistory` y `Dashboard.tsx`.

## Reglas comunes

- **Alcance:** compañías autorizadas del usuario, más los filtros de compañía y cliente. Factor hombre no admite filtro de cliente.
- **Período:** la semana o el turno seleccionado, en `America/Guayaquil`. Solo se evalúa lo ocurrido hasta el momento de la consulta.
- **`N/A — Indicador no aplicable`:** falta una base evaluable (denominador positivo) o información suficiente. No equivale a cero y no muestra denominador ni comparación.
- **Cero:** solo se muestra cuando hay base evaluable y el numerador es cero.
- **Error:** si falla la solicitud o falta un campo esperado, la tarjeta queda en `N/A` y aparece un aviso en la parte superior. La excepción es Rotación de personal, que no muestra aviso.
- **Unidad:** en cobertura, ID e IC cada puesto cuenta una sola vez en el período, aunque falle en varios turnos.

## Resumen

| Tarjeta | Valor principal | Base | Fuente |
| --- | --- | --- | --- |
| Puestos sin cobertura | Cantidad de puestos con algún turno sin relevo | Puestos evaluados | `/api/dashboard/operational-coverage` |
| Puestos sin cobertura idónea — Índice de Desempeño | % de puestos con ID insuficiente | Puestos evaluados | `/api/dashboard/suitability` (`idGapPct`) |
| Puestos sin cobertura idónea — Índice de Compatibilidad | % de puestos con IC insuficiente | Puestos evaluados | `/api/dashboard/suitability` (`icGapPct`) |
| Faltos registrados | Cantidad de inasistencias efectivas, por persona y turno | Agentes-turno | `/api/dashboard/confirmed-absences` |
| Relevos tardíos | % de turnos con relevo tardío | Turnos exigibles al corte | `/api/dashboard/metrics` |
| Incumplimiento de consignas | % de obligaciones incumplidas | Obligaciones vencidas | `/api/dashboard/consignment-compliance` |
| Incidentes críticos abiertos | % de casos que siguen abiertos | Saldo inicial + casos nuevos | `/api/dashboard/critical-incidents` |
| Incumplimiento ruta de supervisión | % de puntos sin visitar | Puntos de ruta exigibles | `/api/dashboard/supervision-route-compliance` |
| Factor hombre | Personal asignado − FHE | No aplica | `/api/dashboard/human-factor` |
| Rotación de personal | % de bajas | Dotación promedio | `/api/dashboard/personnel-rotation` |
| Experiencia del cliente | «—» | Sin fuente | Sin evaluaciones |
| Índice de riesgo operacional | «—» | Sin regla | Sin regla de cálculo aprobada |

## Detalle por tarjeta

### Puestos sin cobertura

- **Población:** puestos con al menos un turno requerido que empezó en el período y cuyo inicio + 2 h ya pasó. No espera a que el turno termine.
- **Condiciones:** punto activo; servicio y puesto comercialmente activos y configurados; asignación operativa del punto no pendiente; turno posterior a la transición operativa del punto, si la hay. El plan puede estar en borrador.
- **Sin cobertura:** algún turno no tiene relevo ejecutado entre inicio − 59 min y el corte. Un relevo posterior a inicio + 2 h también cubre el turno y lo saca del conteo, como en la Consola.
- **Solo cuenta el relevo.** Consignas, patrullas, tareas o reportes no se aceptan como evidencia de cobertura.
- **Nota:** % de puestos cubiertos = (evaluados − sin cobertura) / evaluados × 100.
- **Caché:** el resultado se conserva hasta 20 segundos.
- **Tablas:** `shift_occurrence`, `relief_event`, `post`, `point`, `service`.

### Puestos sin cobertura idónea — Índice de Desempeño (ID)

- **Población:** la misma de Puestos sin cobertura.
- **Insuficiente:** al menos un agente que cubrió el puesto tenía un ID menor al mínimo de su TIER: I 6,5; II 7,5; III 8,5; IV 9,5; sin TIER, 6,5.
- **ID usado:** el guardado en el relevo (`relief_event.incoming_id_score`); si falta, el de la asignación publicada o cerrada de ese agente.
- **Sin relevo o sin ID:** no cuenta como insuficiente y permanece en la base.

### Puestos sin cobertura idónea — Índice de Compatibilidad (IC)

- **Población:** la misma de Puestos sin cobertura.
- **Insuficiente:** al menos un agente que cubrió el puesto tenía un IC menor a 100 en el relevo (`relief_event.incoming_compatibility_index`).
- **Relevo sin IC guardado:** cuenta como 0, es decir, insuficiente. No se usa el IC de la asignación. Falta cuando el puesto no tiene requisitos de habilidades, cuando el agente no tiene habilidades registradas o en relevos anteriores a V259.
- **Sin relevo:** no cuenta como insuficiente y permanece en la base.

#### Regla anterior de IC (antes del cambio de diciembre 2026)

Para revisar datos antiguos (fechas de los cambios en el repositorio, no de despliegue):

- **Hasta el 23/12/2026:** se usaba solo el IC de la asignación.
- **Del 23 al 25/12/2026:** se usaba `coalesce(IC del relevo, IC de la asignación)`; el puesto era insuficiente si era menor a 100.
- **Desde el 25/12/2026:** la regla vigente.

La base también cambió: antes eran solo los puestos con relevo evaluable y ahora son todos los de Puestos sin cobertura. Por eso los porcentajes no son comparables entre reglas. Ejemplos de la regla del 23 al 25/12:

- **Relevo sin IC, asignación con IC 90:** insuficiente, porque usaba el 90 de la asignación.
- **Relevo sin IC, asignación con IC 100:** cumple, porque usaba el 100.
- **Relevo y asignación sin IC:** ese relevo no se evaluaba; no entraba al numerador ni a la base.
- **Relevo sin asignación publicada que coincida con el agente:** la consulta exigía esa coincidencia, así que ese relevo no se evaluaba.

El IC de la asignación se recalcula con los requisitos actuales, por eso no cumplía "vigente al momento del relevo". La regla vigente es la descrita arriba.

### Faltos registrados

- **Cuenta:** personas-turno distintas incluidas en un incidente de Consola `FINALIZED` con ausencia `EFFECTIVE`, para turnos requeridos ya iniciados. Un incidente con dos colaboradores suma dos.
- **No cuenta:** borradores, ausencias programadas, relevos pendientes ni relevos tardíos.
- **Base (agentes-turno):** personas asignadas, titulares y reemplazos, en planes publicados o cerrados de turnos ya iniciados, más las personas-turno con falta. Solo turnos de puestos de cliente, no de Coordinación.
- **Nota:** tasa = faltos / agentes-turno × 100.
- **TPR de faltos (tendencia):** promedio en minutos por incidente, desde inicio − 10 min. Los resueltos cuentan hasta el relevo del reemplazo; los abiertos, hasta el corte min(ahora, fin del período). Sin faltos: `N/A`. La pantalla advierte que hay datos desde el 30/11/2026.
- **Tablas:** `incident_notification`, `operational_assignment`, `shift_occurrence`; para el TPR, también `reporting_coverage_event` y `relief_event`.

### Relevos tardíos

- **T:** hora de inicio del turno (`shift_occurrence.starts_at`).
- **Tardío:** relevo ejecutado después de T−10 min y hasta T+120 min inclusive, sin otro relevo a tiempo (T−59 a T−10). Exactamente en T−10 es a tiempo.
- **Base:** turnos requeridos con persona asignada en un plan publicado o cerrado cuyo T−10 ya pasó. Incluye los pendientes. No aplica las condiciones de estado y configuración de Puestos sin cobertura, así que ambas bases pueden diferir.
- **Sin relevo hasta T+120:** no entra al numerador, pero permanece en la base. Si se ejecuta después de T+120 tampoco es tardío, y cubre el turno en Puestos sin cobertura.
- **Tendencia:** RT (cantidad), TPR (promedio de minutos desde T−10, solo tardíos ejecutados) y HT (histograma: hasta 10, 20, 30, 60 y más de 60 min). TPR y HT vienen de `/api/dashboard/late-relief-histogram`.
- `reliefsOverThreeHours` se calcula en la API, pero no se muestra.

Criterio de Gerencia (respuesta de Rubén, pregunta 05).

### Incumplimiento de consignas

Suma cuatro tipos de obligación. No incluye relevos.

| Tipo | Qué entra en la base | Cuándo incumple |
| --- | --- | --- |
| Consignas configuradas | Una por consigna y turno, si exige confirmación o evidencia, el turno tiene asignación publicada o cerrada y el plazo venció dentro del período | Sin confirmación ni evidencia a tiempo, respuesta `NO_CUMPLIDA` o rechazo VISINT `FAILED` |
| Consignas ad-hoc | Solo las que siguen `PENDING` con horario explícito ya vencido | Siempre: están vencidas y pendientes |
| Controles de acceso | Cada registro de Bitácora de un protocolo `INGRESO` o `AMBOS` | Algún campo rechazado por VISINT |
| Patrullas | Cada ventana programada vencida, dentro de un turno con asignación publicada o cerrada | Sin ejecución, `INCOMPLETA`, `NO_EJECUTADA` o rechazo VISINT |

- **`ALL_TIME`** vence al terminar el turno. **`CALENDAR`** vence al cerrar su ventana; varias ventanas de la misma consigna en un turno son una sola obligación. La ventana debe caber completa dentro del turno.
- **Confirmación anticipada:** si la ventana abre con el turno, vale desde 1 hora antes del inicio.
- **Solo lectura:** una consigna que no exige confirmación ni evidencia no cuenta.
- **Sin relevo:** no elimina la obligación.
- **Varios rechazos** de la misma obligación cuentan una sola vez.
- **`attention` en la respuesta:** puntos con alguna consigna configurada incumplida, incluida la falta de ejecución. No contiene ad-hoc, accesos ni patrullas, y la pantalla actual no lo muestra.

### Incidentes críticos abiertos

- **Fórmula:** casos abiertos al corte / (saldo abierto al inicio + casos nuevos del período) × 100.
- **Casos:** alarmas de pánico e incidentes con severidad `CRITICAL` o `HIGH`. No cuentan hallazgos, vulnerabilidades, otras severidades ni borradores (`DRAFT`).
- **Pánico abierto:** estado `NEW` o `ACKNOWLEDGED` y sin resolver.
- **Reporte abierto:** no está finalizado, cerrado, resuelto ni descartado, y STC no lo ha finalizado. Aprobarlo no lo cierra: solo lo envía a STC.
- **Incidente de Consola abierto:** está `FINALIZED` y aún no tiene reporte operativo vinculado. Cuando lo tiene, solo cuenta el reporte. Ese reporte sigue abierto mientras espera aprobación o la finalización en STC; por eso la Consola puede mostrar menos casos que el Dashboard.
- **Falta de un supervisor o monitor** (puesto de Coordinación): si es `CRITICAL` o `HIGH`, cuenta en la base, pero al finalizar no queda abierta, porque se resuelve en la Consola y no crea un reporte (V263).
- **Vista Turno:** une el turno seleccionado y el anterior.
- **Vista Semana:** usa la semana completa. La nota agrega los casos considerados en los dos últimos turnos, marcados como dato provisional pendiente de ratificación de Gerencia.
- **Comparación:** el período anterior arma su propio conjunto; ambos se evalúan con el estado al momento de la consulta.
- **Historial:** si el período empieza antes del inicio del historial, se muestra `N/A`. V261 no reconstruye las aperturas `HIGH` anteriores; V262 no reconstruye los casos que fueron borrador y se finalizaron antes.
- **Tablas:** `dashboard_critical_case_history`, alimentada por `operator_panic_alarm`, `operator_operational_report` e `incident_notification`.

### Incumplimiento ruta de supervisión

- **Base:** puntos activos distintos de las rutas asignadas a turnos de Supervisión requeridos y ya iniciados, con plan publicado o cerrado.
- **Un punto cuenta una sola vez en el período**, aunque esté en varias rutas o turnos. Se cumple si tuvo visita en al menos uno de ellos.
- **Visita:** evaluación `COMPLETED` del supervisor asignado a ese turno.
- **Sin relevo o sin supervisor asignado:** la ruta cuenta igual.
- **Vista Semana:** la nota agrega el % de los dos últimos turnos, provisional.
- **Tablas:** `shift_occurrence`, `coordination_post`, `assignment_plan`, `supervision_route`, `supervision_route_point`, `supervisor_evaluation`, `operational_assignment`.

### Factor hombre

- **FHE:** suma de `post.fhe` de puestos activos, con punto y servicio activos.
- **Personal asignado:** empleados activos de la compañía con cargo de Agente de Seguridad, Escolta o Monitor, sin indisponibilidad vigente. Un Monitor solo cuenta si tiene alguna asignación publicada o cerrada en un puesto de cliente.
- **Saldo:** personal asignado − FHE. **Exceso** si es positivo, **Déficit** si es negativo (se muestra sin signo) y **Equilibrio** si es cero.
- **Período en curso:** datos actuales.
- **Período terminado:** cierre guardado a las 00:00, 07:00 o 19:00. Si falta el de alguna compañía, `N/A`; no se mezclan cifras actuales.
- **Con filtro de cliente:** `N/A`, porque el personal se asigna por compañía.
- **Tablas:** `post`, `employee_operational_snapshot`, `employee_unavailability_snapshot`, `operational_assignment`, `dashboard_human_factor_snapshot`, `dashboard_human_factor_workforce_snapshot`.

Al seleccionar la tarjeta, la tabla **Personal bajo 80 % de utilización — Factor hombre** reemplaza a Atención requerida:

- **Fuente:** `GET /api/dashboard/human-factor/table`, una sola petición.
- **Personal:** el del alcance de la tarjeta, incluidas las personas excluidas por indisponibilidad, con utilización oficial de 56 días menor a 80 %, de menor a mayor.
- **Utilización:** la del último corte guardado (por defecto, 02:00 y 14:00). No depende de la semana seleccionada.
- **Estado:** **Trabajando** (relevo ejecutado en el turno actual, con su puesto), **Excluido por indisponibilidad** o **Asignado**.
- **Indisponibilidad:** la primera de la semana actual.
- **Sin % oficial:** no se muestra; se indica cuántas personas quedaron fuera.
- **Nombre:** abre la ficha en Recurso Humano.

`GET /api/dashboard/human-factor/personnel` sigue disponible, pero la pantalla ya no lo usa.

### Rotación de personal

- **Fórmula:** bajas / dotación promedio × 100.
- **Bajas:** renuncias, despidos, cierres (de cliente, punto o puesto) y otros motivos, con fecha efectiva dentro del período y hasta ahora. Las inactivaciones sin motivo informado no cuentan.
- **Dotación promedio:** días-persona con membresía primaria en la compañía / días transcurridos. No filtra por cargo.
- **Con filtro de cliente:** usa todo el personal de las compañías que atienden a ese cliente.
- **Precisión:** depende de que RRHH informe ingresos, membresías y todas las bajas.
- **Tablas:** `employee_separation_event`, `employee_operational_snapshot`, `company_membership`.

### Experiencia del cliente e Índice de riesgo operacional

Ambas muestran «—», sin comparación. La primera no tiene evaluaciones; la segunda no tiene regla de cálculo aprobada.

## Vista y período

- **Semana de cobertura:** la actual (predeterminada) y las seis anteriores, de lunes 00:00 al lunes siguiente 00:00.
- **Turno de cobertura:** el actual (predeterminado) y los seis anteriores. Diurno desde las 07:00 y nocturno desde las 19:00, de 12 horas. El nocturno se identifica por la fecha en que comienza.
- No se ofrecen semanas ni turnos futuros.
- El inicio del intervalo está incluido y el fin excluido.
- **API:** `view=week` o `view=shift&shiftStart=<instante ISO UTC de las 07:00 o 19:00 de Ecuador>`. Sin `view`, las consultas que aceptan `period=7d|30d|6m` conservan esa ventana; sin ninguno, usan la semana.

## Comparación con el período anterior

Se compara con el intervalo inmediatamente anterior de igual duración y los mismos filtros.

| Tarjetas | Unidad |
| --- | --- |
| ID, IC, Relevos tardíos, Consignas, Incidentes críticos, Ruta y Rotación | Puntos porcentuales (pp) |
| Puestos sin cobertura y Faltos registrados | Variación relativa (%) |
| Factor hombre | Diferencia del FHE, no del saldo |

- **Período en curso:** el valor actual llega hasta ahora y se compara con el período anterior completo, no con el mismo tramo.
- **Incidentes críticos en Vista Turno:** compara el bloque de dos turnos con los dos turnos previos.
- **Factor hombre:** el período anterior usa el cierre guardado; si falta, no hay comparación.

Si el valor anterior es cero en una variación relativa, se muestra el cambio absoluto y `S/D`. Si falta el dato anterior, «Sin comparación disponible».

## Atención requerida

La tabla muestra los casos pendientes de Consola, Novedades y Consignas del período, compañía y cliente seleccionados. No es el desglose de la tarjeta elegida. Ver `docs/DASHBOARD_ATENCION_REQUERIDA.md`.

## Referencias

- Cobertura de Asignaciones: `docs/DECISIONS.md` (SGI-06-DEC-022).
- Mínimos de ID por TIER y definición de IC: `docs/modules/MODULE_SGI-06_ASIGNACIONES.md`.
- Índice de Riesgo de Punto de ATS: `docs/modules/MODULE_SGI-05_ATS_PENDIENTE.md`.
