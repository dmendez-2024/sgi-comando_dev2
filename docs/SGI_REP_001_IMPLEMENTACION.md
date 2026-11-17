# SGI-REP-001 v2.1 — implementación

Ubicación: **Reportes → Reportería Ad-Hoc**. Biblioteca de solo lectura con pestañas Por Turno/Semanal, fechas, turno, compañía, ámbito, estado, versión, historial, previsualización y descarga autenticada. No hay generación manual desde el navegador.

Especificación conservada en [SGI-REP-001 v2.1](spec/SGI-REP-001_v2.1.md), SHA-256 `86561d27ef21a6b03e939b090529a3448d0e4371a82a05584a81f4d11628dd64`.

## Implementado

- Dispatcher cada minuto; vencimientos 07:50/19:50 en `America/Guayaquil`. Nocturno atribuido al día de inicio. Recuperación configurable de ejecuciones omitidas (2 días por defecto, máximo 30).
- Un informe nacional y uno por cada compañía SECURITY del catálogo CORE para cada turno. Kaibil, tipo COORDINATION, queda fuera. Si el catálogo nacional no contiene siete compañías, se informa la discrepancia y no se declara completo.
- El semanal del lunes depende de los ocho informes AVAILABLE del nocturno del domingo. Mientras falten, aparece PENDING con motivo; no se publica un semanal definitivo prematuramente.
- Jobs persistidos, bloqueo pesimista por job, unicidad por ámbito/período, reintentos de 15 minutos. Un origen sin cambios no crea otra versión. Cambios de fuentes producen nueva versión y marcan REPLACED la anterior.
- Snapshot de cálculo y PDF guardados en PostgreSQL privado, hash SHA-256, versión de plantilla/algoritmo, rango real de turnos, corte con offset, IDs de turnos y evidencia. Se descargan los mismos bytes persistidos. Las migraciones V155/V157 protegen actualización/eliminación del documento, conservando la adopción del tenant canónico de CORE.
- Plantilla PDF vectorial A4 de tres páginas: diez métricas, NDO/ranking; cobertura; consignas en dos bandas. Compañía muestra solo su fila, sin ranking de pares. La fórmula NDO no se imprime.
- NDO-v1.0: pesos 20/12/8/10/8/10/10/8/7/7, umbrales originales, raíz cuadrada, topes 89/79/69 y HALF_UP final. Nacional se recalcula desde numeradores/exposiciones agregados, nunca promediando notas.
- Fórmulas de cobertura y embudo VISINT/COMANDO/Sanciones, totales ponderados, N/A con denominador cero y sanciones que pueden superar 100 %.
- PM14 por tipo y ámbito sobre los 14 días operativos anteriores al período; no se salta silenciosamente un turno inválido para buscar otro más antiguo. Los valores conocidos de snapshots INCOMPLETE pueden ser comparables por métrica; los ausentes quedan ND (n/14). Para índices se exige base numerador/denominador y se agrega ponderadamente.
- Permisos: Presidencia, Gerencia General y ambos alias del Director Nacional acceden a nacionales y compañías. Coordinador accede exclusivamente a membresías COMPANY explícitas; el alcance regional no amplía su acceso. Asistentes/comercial/LATAM no reciben permisos adicionales por inferencia. Listado, opciones, detalle, PDF e historial se filtran en backend. IDs fuera de alcance devuelven 404.

## Fuentes locales y límites efectivos

El adaptador local obtiene obligaciones reales desde `shift_occurrence`, separadas por códigos explícitos DAY/D/DIURNO/D12 y NIGHT/N/NOCTURNO/N12. Códigos distintos, como T1, requieren su contrato: no se clasifican suponiendo horas universales.

Los valores D01, D02, D03, D04, D05, D06 y D08 se calculan con las reglas actuales de SGI aplicadas al período y a los turnos seleccionados. D01 semanal conserva Punto×turno; D02/D03/D06/D08 conservan porcentajes. D04 mantiene el significado técnico de turnos publicados sin relevo, **sin convertirlo en ausencia laboral confirmada M04**. Las revisiones VISINT simuladas bloquean D06 productivo.

**No está aprobada la reportería productiva completa.** El adaptador deja ND los contratos pendientes: intervalos efectivos de cobertura M01, ausencias confirmadas, estadísticos de reemplazos, stock histórico de incidentes, factor humano, atribución de rotación por turno/dotación media, identidad exigible del embudo y decisiones definitivas con sanciones. Las matrices conservan todas sus columnas; no sustituyen datos ausentes por cero. NDO permanece NO EVALUABLE mientras falte cualquiera de sus diez insumos o la condición del tope por cobertura crítica. Por esa dependencia, el semanal puede permanecer PENDING.

`ReportingEvidenceProvider` es una interfaz CDI interna para incorporar contratos aprobados desde fuentes trazables, sin endpoint público de escritura. Aporta por compañía:

- `ndoInputs.M01…M10`: x, d, formallyNotApplicable; y `criticalGapAtLeast15Minutes`.
- `coverage`: cantidades, scheduledAssignments, requiredDistinctPosts, completedReliefEvents, totalReliefMinutes y min/máx.
- `consignments`: cantidades conciliadas de las quince columnas; los porcentajes se recalculan centralmente.
- `byType.DAY/NIGHT.metrics`: diez valores con unidad, agregación, numerador/denominador y referencias de evidencia, y estado de operación/cierre.

Un proveedor debe resolver la misma cohorte de instancias y decisiones definitivas al corte, deduplicar por identidad, excluir datos simulados y documentar su versión. No se deben habilitar valores productivos basándose solo en las etiquetas de la captura del 15-nov-2026. Faltan las confirmaciones funcionales enumeradas en §13 del documento fuente; esta implementación no las presupone resueltas.

## Identidad gráfica

`SGI_REPORTING_CORPORATE_LOGO_PATH` apunta a un PNG/JPEG oficial de Cajamarca montado en el backend. No se reutiliza el logo de SGI:Comando como si fuera el corporativo. Si falta, el PDF lleva identidad textual y LOGO_PENDIENTE, permaneciendo INCOMPLETE. El logo de compañía procede del maestro CORE (`company.logoDataUrl` y sourceVersion); imágenes remotas no se descargan durante la generación. Su ausencia usa el corporativo disponible y deja constancia del pendiente.

## Contrato HTTP

Todas las rutas requieren la autenticación habitual del proyecto. No se agregan credenciales ni parámetros de usuario.

| Método/ruta | Respuesta |
|---|---|
| GET `/api/reports/operational/options` | national y compañías autorizadas |
| GET `/api/reports/operational` | items y hasMore; páginas de 50 |
| GET `/api/reports/operational/{id}` | snapshot inmutable autorizado |
| GET `/api/reports/operational/{id}/pdf?download=false` | PDF guardado, inline o attachment, Cache-Control privado y hash |

Filtros: from/to (fechas operativas incluidas, máximo 366 días), frequency=SHIFT/WEEK, type=DAY/NIGHT/WEEK, scope=NATIONAL/COMPANY, companyId, status, history, version y page. Sin history se presenta la última versión. No se devuelve contenido nacional a coordinadores, aunque se solicite por filtro o ID conocido.

## Configuración y validación

- `SGI_REPORTING_ENABLED=true` activa el dispatcher; desactivado en pruebas.
- `SGI_REPORTING_CATCHUP_DAYS=2` controla recuperación tras paradas.
- `SGI_REPORTING_CORPORATE_LOGO_PATH` requiere el activo oficial, sin redibujarlo.
- Aplicar migraciones y reconstruir backend/frontend para que el entorno en ejecución incorpore el cambio.

Pruebas focalizadas: `ReportingMathTest`, `OperationalReportPdfTest`, `AutomaticReportResourceTest`. Incluyen el dataset aprobado 100/80/20/15/6/3, sanciones >100 %, ponderación nacional, datos ausentes, topes NDO, calendario dominical, PM14 incompleto, tres páginas, aislamiento de compañía, identidad de bytes históricos e idempotencia. El PDF de ensayo tiene marca DATOS SIMULADOS y se genera únicamente bajo target/reporting-preview.

Validación del 17-nov-2026: compilación TypeScript/Vite satisfactoria; 11 pruebas focalizadas aprobadas sobre una copia aislada de la base local vigente, con scheduler desactivado. Migraciones V155/V157 verificadas en esa copia. La aplicación y base operativas no se reiniciaron ni migraron como parte de esta validación.
