# CHANGELOG — CNS v0.1.2

## Consulta coordinada — 25 de noviembre de 2026

- Tabla conectada a páginas del servidor: cinco fuentes, alcance por tenant/compañía, filtros, total real y orden estable.
- Fechas inclusivas en Guayaquil por fecha principal; los cumplimientos usan ejecución con confirmación como respaldo.
- CSV completo mediante consulta de exportación con los filtros aplicados; tarjetas y catálogos sobre todo el alcance, independientes de la tabla.
- Punto depende de Compañía y Cliente; al cambiar Compañía se limpian Punto, Puesto y Responsable.
- Detalle recuperable por identificador aunque no esté en la página; se conservan revisión y evidencias existentes.
- Fallos completos de consulta muestran total desconocido y bloquean exportación.
- Migración `V187__consignment_execution_inbox.sql`: vista de lectura e índices de consulta. Contrato y límites en [API_CONSIGNAS_EXECUTIONS.md](API_CONSIGNAS_EXECUTIONS.md).

## Versión inicial

- Nueva página Operaciones > Consignas.
- Incorpora Relevos, Patrullas y Consignas ad-hoc.
- No incorpora Bitácora porque existe la vertical BIT dedicada.
- Añade triage de alcance por rol.
- Añade filtros, KPIs, progreso, detalle rápido, timeline y exportación CSV.
- Pantalla de consulta solamente.


## Ajustes v0.1.1
- Reordenamiento de filtros en tres filas según validación UAT.
- Nuevo filtro de Puesto.
- Dependencias: Punto requiere Cliente; Puesto requiere Punto; Responsable requiere Compañía.
- Fechas obligatorias con rango máximo de 1 año.


## Corrección v0.1.2
- Se corrige selector CSS truncado de v0.1.1 que aplicaba `display:grid` de cinco columnas a los paneles principales.
- Se restaura el layout aprobado: panel principal + detalle lateral.
- Se mantienen los filtros dependientes y validación de rango máximo de 1 año.
- Se agregan guardrails `min-width:0` y ancho mínimo de tabla para evitar nuevos colapsos visuales.
