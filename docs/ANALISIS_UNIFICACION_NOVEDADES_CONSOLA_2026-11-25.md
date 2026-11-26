# Análisis: unificación de Novedades en la Consola (fase 1 — inventario)

**Fecha:** 25 de noviembre de 2026
**Requerimiento:** `SGI_COMANDO_CR_Unificacion_Novedades_v0.1.md` y diagrama "Flujo funcional propuesto".
**Alcance de este documento:** fase 1 del plan del CR (inventario documental y técnico). **No se modificó código.** Contiene la matriz requerimiento–evidencia, los hallazgos, las discrepancias y las decisiones que deben escalarse antes de implementar.

## 1. Fuentes revisadas

| Fuente | Ubicación | Estado |
|---|---|---|
| Flujo de Novedades del Operador | `sgi-operador_dev/docs/NOVEDADES_WORKFLOW_CORE_2026-11-05.md` | Encontrado y usado. |
| Pendientes de Sistemas | `sgi-operador_dev/docs/SGI_OPR_PENDIENTES_SISTEMAS_2026-09-26.pdf` | Encontrado; no revisado en detalle en esta fase. |
| Catálogo oficial de incidentes | `backend/src/main/resources/db/migration/V177__category_catalog_incident.sql` y tablas `incident_category_catalog`, `incident_subcategory_catalog`, `incident_type_catalog`, `incident_severity_catalog` | Encontrado y usado. |
| Contrato temporal de reportes del Operador | `docs/SGI_OPR_REPORTS_TEMPORARY_CONTRACT.md` | Encontrado y usado. |
| Sanciones / DHO | `docs/SGI_COM_DHO_SANCTIONS_v1.md`, `SanctionRules.java` | Encontrado. |
| UI/UX Consola y Novedades | `docs/UI_UX_CONSOLA_2026-11-18.md`, `docs/UI_UX_PILOTO_NOVEDADES_2026-11-16.md` | Encontrado. |
| Contratos `SGI_OPR_SGI_COM_0025_v001` y `0026_v001` | — | **No encontrados** en `sgi-comando_dev` ni `sgi-operador_dev`. |
| `REPORTE_ACTIVIDADES_SGI_UNIFICADO_04_AL_06_NOV_2026.pdf` | — | **No encontrado.** |
| Matriz de estados (imagen de WhatsApp) y capturas del 25/11 | Solo se citan en el CR | No disponibles para esta revisión. |

## 2. Hallazgos principales

1. **Los Incumplimientos no son registros: se calculan en cada consulta.** `NonComplianceResource` arma la lista con una consulta sobre asignaciones, relevos, bitácoras, consignas y patrullas. No hay tabla de incumplimientos ni estado guardado; la pantalla les pone "Vencida" fijo (`ConsolaMonitor.tsx:221`). **Para que pasen por Pendiente → Confirmada/Descartada → Finalizado (diagrama) hace falta guardarlos.** Es una decisión de diseño, no un cambio de etiqueta.
2. **Ya existe un camino "Registrar como Novedad" con el catálogo oficial, pero es manual.** Desde un incumplimiento, la Consola abre "Notificar Incidente" con subcategoría y tipo del catálogo ya elegidos (`ConsolaMonitor.tsx:206-211`, `:571`). Desde VISINT existe "Generar sanción", que también crea un incidente (`:553`). El diagrama puede apoyarse en ese flujo en vez de crear una entidad nueva.
3. **El catálogo oficial ya cubre los incumplimientos, con dos diferencias:**

   | Incumplimiento | Correspondencia actual | Observación |
   |---|---|---|
   | Relevo no realizado | Servicio › Asistencia y Puntualidad › Relevo tardío | "No realizado" ≠ "tardío": **validar**. |
   | Bitácora sin registros | Servicio › Cumplimiento Operativo › Bitácora incompleta | Validar. |
   | Consigna no cumplida | Servicio › Cumplimiento Operativo › Falta de cumplimiento de consignas | Coincide. |
   | Patrulla no ejecutada | Servicio › Cumplimiento Operativo › Patrulla no ejecutada | Coincide. |
   | Patrulla incompleta | Servicio › Cumplimiento Operativo › **Patrulla no ejecutada** | **Discrepancia:** el catálogo tiene el tipo "Patrulla incompleta" y no se usa. |

4. **VISINT no tiene correspondencia en el catálogo.** No hay un tipo para "foto o rostro bajo el umbral". Los candidatos (Seguridad › Accesos No Autorizados › Suplantación; Servicio › Cumplimiento Operativo › …) cambian el significado. **Escalar.**
5. **Las sanciones no guardan categoría del catálogo.** La tabla `sanction` tiene criticidad (Leve/Media/Grave), descripción, origen (`SUPERVISION`, `INCIDENT`, `SYSTEM`) y `origin_detail`, pero no subcategoría ni tipo. Las que vienen de un incidente ya están vinculadas a él (1 en docker); las de Supervisión (18) y Sistema (9) no tienen novedad propia. RF-02 pide "conservar las categorías de faltas registradas": **hoy esa categoría no existe en la sanción**.
6. **El Operador no tiene estado Finalizado.** El flujo oficial de reportes define `PENDING`, `CONFIRMED`, `DISCARDED` y `APPROVED`, con transiciones y roles (`NOVEDADES_WORKFLOW_CORE_2026-11-05.md:13-25`). El diagrama y el CR agregan **Finalizado** después de Confirmada y de Aprobada: **es una transición nueva, no documentada.** La pantalla ya acepta `FINALIZED` para reportes (`ConsolaMonitor.tsx:155`), pero el flujo oficial no lo define.
7. **Cada fuente tiene su propio ciclo de estados, distinto del común:**

   | Fuente | Estados reales (código) | Dónde |
   |---|---|---|
   | Reportes Operador | PENDING, CONFIRMED, DISCARDED, APPROVED | flujo oficial |
   | Incidentes de Consola | DRAFT, FINALIZED | `IncidentNotificationResource.java:92` |
   | Sanciones | PENDING_APPROVAL, APPROVED, REJECTED, REGISTERED, IMPUGNED, FIRM, ANNULLED | `SanctionRules.java:25-31` |
   | VISINT | sin decisión → Nueva; CONFIRMED → Reconocida o Resuelta si su incidente está finalizado; DISMISSED → Resuelta | `ConsolaMonitor.tsx:191`, `VisintExceptionRules.java` |
   | Alarmas de pánico | NEW, ACKNOWLEDGED, RESOLVED | `OperatorPanicResource.java` |
   | Incumplimientos | ninguno (calculado; se muestra "Vencida") | hallazgo 1 |

8. **Las pestañas actuales están en un solo lugar.** `ConsolaMonitor.tsx:683-689` (Todos, Incumplimientos, Novedades, Sanciones, Excepciones VISINT, Alarmas). Sanciones usa otro panel con otra tabla (`SanctionReviewPanel`). **Novedades › Sanciones** (menú de Novedades, aprobación de Graves) usa el mismo componente y es un módulo de negocio aparte: quitar la pestaña de la Consola no lo afecta.
9. **La paginación y los filtros ya están en el servidor** para todas las fuentes (commit `c10fb803`), así que una bandeja unificada puede reutilizarlos sin cargar listas completas.

## 3. Matriz requerimiento – evidencia

| Req. | Evidencia oficial | Evidencia código | Comportamiento actual | Cambio propuesto | Decisión pendiente | Prueba |
|---|---|---|---|---|---|---|
| RF-01 Incumplimientos en Novedades | Catálogo V177 (Servicio › Asistencia y Puntualidad / Cumplimiento Operativo) | `NonComplianceResource`; `ConsolaMonitor.tsx:206-221` | Pestaña propia; calculados; estado fijo "Vencida"; sin registro | **Vista:** mostrarlos dentro de Novedades con subtipo Incidente y motivo del catálogo. **Gestión:** requiere persistir el incumplimiento o convertirlo en incidente | D1, D2, D3 | CA-01, CA-02, CA-03 |
| RF-02 Sanciones en Novedades | `SGI_COM_DHO_SANCTIONS_v1.md`; `SanctionRules.java` | `SanctionReviewResource`, `SanctionReviewPanel.tsx` | Pestaña propia con otra tabla | Mostrarlas en Novedades con la tabla de Novedades; criticidad, estado de sanción e historial en el detalle; las de incidente se muestran vinculadas a su incidente, sin duplicar | D4, D5 | CA-04, CA-05, CA-06, CA-12 |
| RF-03 VISINT en Novedades | Sin tipo en el catálogo | `VisintExceptionResource`, `visintStatus` | Pestaña propia; decisión del monitor (CONFIRMED/DISMISSED) | Mostrarlas en Novedades como pendientes de revisión, conservando decisión y evidencia | D6 | CA-07, CA-08 |
| RF-04 Tabla base de Novedades | `UI_UX_PILOTO_NOVEDADES_2026-11-16.md` | Tabla "Casos operativos" de la Consola | Sanciones usa otra tabla | Usar la tabla de Novedades para todo; agregar filtros Subtipo y Origen | D7 | CA-14 |
| RF-05 Alarmas con estados de Novedades | `PANIC_ALARM_INTEGRATION_2026-11-23.md` | `OperatorPanicResource` | NEW → ACKNOWLEDGED → RESOLVED | Mantener la pestaña; mostrar estado de gestión equivalente sin perder el ciclo técnico | D8 | CA-09 |
| RF-06 Conservar estados y trazabilidad | Flujo oficial de reportes; reglas de sanciones | Cada recurso guarda su historial | Cada fuente con su estado | Proyección: estado de gestión calculado + estado de origen en el detalle; no migrar datos | D2 | CA-16, CA-17, CA-19 |

## 4. Decisiones que deben escalarse antes de implementar

- **D1 — ¿Proyección o registro nuevo?** Opción A: la bandeja solo **muestra** todas las fuentes juntas (sin tabla nueva) y la gestión sigue en cada fuente. Opción B: cada evento se **registra como Novedad** (como dice el diagrama), con estado propio. La B es necesaria si los incumplimientos deben pasar por Pendiente/Confirmada/Finalizado (hallazgo 1).
- **D2 — Estado Finalizado y transiciones comunes.** El flujo oficial no tiene Finalizado ni la ruta Confirmada → Finalizado sin aprobación. Confirmar si se agrega, para qué subtipos y qué rol lo ejecuta.
- **D3 — "Relevo no realizado" vs "Relevo tardío", y "Patrulla incompleta".** Confirmar el tipo oficial de cada incumplimiento (hallazgo 3).
- **D4 — Categoría de las sanciones.** Las sanciones no tienen subcategoría ni tipo del catálogo. ¿De dónde sale la "categoría de falta" para las de Supervisión y Sistema? ¿Se agrega a la sanción o se deja "pendiente de clasificación"?
- **D5 — Estado de gestión de una sanción.** Rechazar una sanción no implica descartar el hecho, y Registrada en RRHH no implica Confirmada (CR §5.3). Definir la correspondencia por estado.
- **D6 — Clasificación de VISINT.** No hay tipo en el catálogo para "bajo el umbral". ¿Se crea uno, se usa uno existente o queda pendiente?
- **D7 — Filtro y columna Origen.** Valores propuestos a partir de los productores reales: Operador, Consola, Supervisión, Sistema (incumplimiento o sanción automática), VISINT. Confirmar nombres y ubicación (columna o línea secundaria).
- **D8 — Alarmas.** ¿Siguen solo en su pestaña o también aparecen en Novedades? Correspondencia NEW → Pendiente, ACKNOWLEDGED → Pendiente o Confirmada, RESOLVED → Finalizado o Descartada: definir la regla.
- **D9 — Quién revisa.** El CR menciona "las que revisa el agente". Hoy confirma/descarta el agente entrante o el Supervisor (reportes), aprueba el Asistente o el Coordinador, y el monitor decide VISINT. No se amplían permisos sin autorización.
- **D10 — Contadores de las tarjetas.** Con todo dentro de Novedades, "Novedades pendientes" incluiría incumplimientos, VISINT y sanciones. Confirmar qué tarjetas se mantienen y cómo se cuentan sin duplicar.

## 5. Propuesta de implementación por etapas

**Etapa 1 — reorganización visual, sin cambiar estados ni datos (se puede hacer con D7 y D8 resueltas).**
- Pestañas: `Todos · + Notificar Incidente · Novedades · Alarmas electrónicas`.
- Novedades muestra, con la tabla de Novedades y paginación en el servidor: reportes e incidentes (como hoy), incumplimientos, VISINT y sanciones. Nuevos filtros **Subtipo** y **Origen**.
- El estado que se muestra es el de cada fuente, tal como hoy, sin estado común todavía. El detalle de cada fila conserva sus acciones actuales (notificar incidente, decisión VISINT, ver sanción).
- Sin migraciones ni cambios de contratos. Se puede volver atrás con una bandera de configuración.

**Etapa 2 — estado de gestión común (requiere D1, D2, D5, D6 y D9).**
- Calcular o guardar el estado común (Pendiente, Confirmada, Aprobada, Finalizado, Descartada) y mostrar el de origen en el detalle.
- Si D1 = registro nuevo: tabla de novedad vinculada a su origen, idempotente por productor y referencia, con migración reversible y simulación de conteos antes de activarla.

**Etapa 3 — clasificación completa (requiere D3, D4 y D6):** motivos del catálogo para todas las fuentes y manejo de los casos sin correspondencia.

## 5.1 Etapa 1 implementada (25 de noviembre de 2026)

Solo reorganización de pestañas; sin cambios de estados, datos, migraciones, contratos ni permisos.

- **Pestañas:** `Todos · + Notificar Incidente · Novedades · Alarmas electrónicas` (`ConsolaMonitor.tsx`). Se quitan Incumplimientos, Sanciones y Excepciones VISINT.
- **Novedades** muestra en la tabla de Novedades: reportes del Operador, incidentes de Consola, incumplimientos, excepciones VISINT y sanciones de Supervisión y del Sistema. La columna Categoría dice "Novedades"; el ícono y la línea secundaria del título indican el origen (por ejemplo "Incumplimientos · Relevo no realizado", "VISINT · Bitácora", "Sanciones · Supervisión").
- **Sanciones de un incidente** no se repiten como fila: se ven en el detalle de su incidente (CA-12).
- **Estados de gestión (decisión del 25/11, solo los de la documentación oficial):** la tabla, el filtro Estado y las tarjetas usan **Pendiente, Confirmada, Descartada y Aprobada**. No se usan "Nueva" ni "Finalizado". El estado propio de cada fuente no cambia en la base y se muestra en el detalle como "Estado de origen". Correspondencia aplicada (es una presentación, no una migración):

  | Fuente | Estado de origen → estado de gestión |
  |---|---|
  | Reporte del Operador | Pendiente → Pendiente; Confirmada → Confirmada; Aprobada y Finalizado → Aprobada; Descartada → Descartada |
  | Incidente de Consola | Borrador → Pendiente; Finalizado → Confirmada |
  | Incumplimiento | Vencida → Pendiente |
  | VISINT | sin decisión → Pendiente; no cumple confirmado → Confirmada; descartada por el monitor → Descartada |
  | Sanción | Pendiente de aprobación → Pendiente; Aprobada, Registrada en RRHH, Impugnada y Firme → Aprobada; Rechazada y Anulada → Descartada |
  | Alarma de pánico | Nueva → Pendiente; Reconocida y Resuelta → Confirmada |

  La tarjeta "Alarmas activas" sigue contando nuevas y reconocidas por su estado técnico. "Novedades pendientes" ahora incluye los incidentes en Borrador (Pendiente). Verificación en docker: Pendiente 2751 + Confirmada 11 + Descartada 6 + Aprobada 18 = 2786, igual que la base. Estas correspondencias deben validarse con Gerencia (decisiones D2, D5 y D8).
- **Prioridad:** las sanciones no muestran prioridad ("—"): tienen criticidad (en el subtipo, "Sanción Leve/Media/Grave") y no se convierte una en otra.
- **Fechas:** en sanciones, "Última actualización" muestra la fecha de registro y el rango filtra por la fecha del hecho, como en la antigua pestaña Sanciones. Incumplimientos y VISINT conservan los campos documentados en `c10fb803`.
- **Detalle:** cada fila abre su detalle actual con sus acciones (Notificar incidente, decisión VISINT, sanción con evidencias e historial). El detalle de sanción se extrajo a `SanctionDetailDrawer` y lo usan la Consola y Novedades › Sanciones.
- **Novedades › Sanciones** (aprobación de Graves) no cambia.
- **Servidor:** la página de sanciones acepta `city` y `origins`, y la búsqueda incluye el código `SAN-…`.
- **Tarjetas:** sin cambios (D10 pendiente).

Verificación en docker (usuario monitor, 26/10–25/11): Novedades = Todos = **2786** = 1543 incumplimientos + 1199 VISINT + 17 reportes/incidentes + 27 sanciones (18 Supervisión + 9 Sistema; la de Incidente no se repite). Página 2 sin repetidos; Estado Descartada 5, Finalizado 13; búsqueda `SAN-` 27; detalle de sanción, incumplimiento y VISINT con sus acciones; Novedades › Sanciones (coord) 28. Backend: 645 pruebas, mismas 8 fallas previas (requieren levantar el servidor o ya fallaban), sin fallas nuevas.

## 6. Riesgos

- Cambiar solo etiquetas incumple el CR (§12, resultado esperado) y puede ocultar diferencias reales de estado.
- Guardar incumplimientos (D1 = B) requiere reglas de reconciliación para relevos tardíos y operación sin conexión (CA-03); hoy esas reglas viven en la consulta.
- Mostrar sanciones a más roles al unificarlas: la bandeja debe respetar el alcance actual de cada fuente (CA-15, CA-20).

## 7. Pruebas

En esta fase no se ejecutaron pruebas ni se modificó código. Las verificaciones de conteos por fuente (paginación en el servidor) son del commit `c10fb803` y están documentadas en ese cambio.
