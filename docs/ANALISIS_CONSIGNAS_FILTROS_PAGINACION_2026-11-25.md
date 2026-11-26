# Consignas: filtros, conteos y paginación

Fecha: 25 de noviembre de 2026. Análisis de Operaciones → Consignas en la rama `Areyes`.

## Alcance y estado

Este documento registra el comportamiento observado en el código y las decisiones tomadas en la conversación. La paginación coordinada del servidor **está pendiente**. El único ajuste aplicado en `Areyes` durante este análisis es que las opciones de **Punto** dependen de la Compañía y el Cliente seleccionados; cambiar de Compañía limpia Punto, Puesto y Responsable. No se hizo commit ni push.

No se consultaron datos de producción ni se verificó el caso concreto de los 58 registros mediante respuestas de red o base de datos. Las causas de esa diferencia siguen siendo hipótesis hasta comparar los registros reales.

## Cómo funciona hoy la pantalla

- Combina cinco fuentes: propuestas de consigna pendientes, cumplimientos de consignas, ejecuciones de patrulla, relevos y cierres de puesto.
- El backend aplica el alcance de acceso del usuario en cada fuente. El frontend combina las respuestas y luego aplica búsqueda, filtros, orden y paginación local.
- **Ejecuciones (n)** cuenta los registros recibidos que pasan los filtros. El paginador de la tabla divide ese conjunto; avanzar una página no pide los siguientes registros al servidor.
- Buscar aplica los valores seleccionados y vuelve a cargar las fuentes. La búsqueda de texto compara código, nombre, cliente, punto, puesto, responsable, compañía y ciudad, sin distinguir mayúsculas. No busca instrucción, comentario ni resultado.
- Los filtros de Ciudad, Compañía, Cliente, Punto, Puesto, Tipo, Estado y Responsable se combinan. Compañía y los demás catálogos se construyen a partir de los registros cargados; la comparación usa el nombre exacto, no un identificador estable. Punto requiere Cliente y ahora se limita además por Compañía. Puesto requiere Punto. Responsable requiere Compañía.
- Fecha inicio y fecha fin son obligatorias; se rechaza un rango invertido o mayor a un año. El frontend compara ambas fechas, incluidas, con la fecha principal del registro: ejecución o recepción en relevos, inicio en patrullas, envío en propuestas, ejecución o confirmación en cumplimientos, confirmación en cierres. No se incluyen intervalos solo porque crucen el rango.
- Cumplimientos se consultan además por `confirmed_at` en el backend. Si ejecución y confirmación caen en días diferentes, esa consulta y el filtro visible pueden no seleccionar el mismo conjunto.
- Exportar CSV descarga todos los resultados filtrados que **ya fueron cargados**, no solo la página visible; por los topes actuales puede omitir registros del servidor.
- Las tarjetas KPI se calculan sobre el conjunto cargado (`scoped`), sin aplicar los filtros de la tabla. Por tanto, pueden ser parciales. La documentación de Consignas las presenta como resumen de triage por alcance y no establece que sigan los filtros de búsqueda ni un período específico.

## Topes actuales por fuente

| Fuente | Comportamiento actual | Efecto |
| --- | --- | --- |
| Relevos | `GET /api/consignments/executions/reliefs?limit=100`; backend máximo 100 | Los siguientes relevos no llegan a la pantalla. |
| Cierres de puesto | Consulta inicial máxima 500; devuelve máximo 100 para la solicitud actual | Pueden quedar cierres fuera, incluso antes de aplicar filtros. |
| Patrullas | Consulta máxima 200 antes del filtro de compañías en Java | Una compañía autorizada puede tener registros fuera de esos 200 globales. |
| Propuestas pendientes | Consulta máxima 200 antes del filtro de compañías en Java | El desglose por compañía puede quedar incompleto. |
| Cumplimientos | Consulta por rango de `confirmed_at`, sin tope fijo en el recurso revisado | Es la única fuente de esta vista que recibe el rango del backend. |

Si existen 560 relevos que cumplen un filtro, hoy no se cargan los siguientes 100 al llegar al tope: como máximo llegan 100 y `Ejecuciones` solo cuenta los que pasen los filtros dentro de ese lote. El total de la pantalla puede sumar registros de varias fuentes, por lo que no tiene un máximo único de 100.

## Diferencia entre «Todas» y la suma por Compañía

`Todas` comprende los registros entregados por las fuentes dentro del alcance del usuario. Filtrar por una Compañía compara el texto `companyName` del registro. El frontend muestra `—` si una respuesta carece de ese nombre. Esto **no prueba** que el registro esté guardado sin `company_id`; puede faltar el nombre en la respuesta o su relación. Tampoco se confirmó que haya registros `—` en el caso reportado.

Para explicar la diferencia concreta de 58 hay que comparar, con las mismas fechas y demás filtros, el total por cada valor de Compañía incluido `—`, la respuesta de cada fuente y el `company_id`/nombre de sus registros. También debe compararse el contador total, no solo las filas visibles de cada página. Presidente y Director Nacional pueden recibir conjuntos diferentes según el alcance aplicado en backend; los topes previos al filtro de compañía pueden introducir una diferencia adicional.

## Comportamiento acordado para la mejora

1. Una consulta coordinadora debe aplicar alcance del usuario, filtros y rango de fechas en el servidor y devolver `items`, `total`, `page` y `size` para el conjunto combinado de las cinco fuentes, ordenado por fecha principal descendente con desempate estable.
2. `Ejecuciones (n)` debe usar el total real filtrado; cambiar de página debe solicitarla al servidor. El número de filas por página puede seguir el control actual.
3. Mantener la regla actual de fechas principales indicada arriba, con extremos incluidos. Resolver la discrepancia entre `confirmed_at` y `executedAt` de cumplimientos para que el total y la página usen la misma regla.
4. Exportar debe incluir **todos los resultados filtrados**, aunque no estén en la página visible. La exportación debe aplicar el mismo alcance, filtros y orden que la consulta paginada.
5. Las tarjetas deben seguir representando el resumen del alcance operativo completo, independientemente de los filtros de la tabla, según la documentación actual. Sus conteos no deben depender de los topes de los listados.
6. Conservar la apertura de detalle, revisión de propuestas, evidencias y permisos existentes. Un fallo de una fuente no debe presentarse como total completo sin informar el error.

## Pendientes de implementación

La consulta coordinadora, el contrato de API, la conexión de la tabla a páginas del servidor, la exportación completa y el cálculo completo de tarjetas **no están implementados**. Requieren revisar los índices y el costo de los conteos, preservar el alcance por rol, evitar duplicados y mantener el detalle disponible aunque el registro no esté precargado.

## Referencias de código y documentación

- `frontend/src/pages/ConsignasExecution.tsx`: fuentes, filtros, conteo, tarjetas, paginación y CSV.
- `frontend/src/api.ts`: URLs consumidas por la pantalla.
- `backend/src/main/java/com/cajamarca/sgi/comando/consignments/ConsignmentReliefResource.java`.
- `backend/src/main/java/com/cajamarca/sgi/comando/consignments/ConsignmentComplianceQueryResource.java`.
- `backend/src/main/java/com/cajamarca/sgi/comando/operator/OperatorResource.java`: propuestas, patrullas y cierres.
- `docs/CHANGELOG_CNS_v0.1.md` y `docs/UI_UX_CONSIGNAS_2026-11-16.md`.
