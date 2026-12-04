# Publicaciones versionadas de Asignaciones

Contrato de la entrega: una revisión de planificación no altera la operación hasta publicarse. La última publicación permanece activa durante la edición. Los cambios de planificación solo afectan turnos cuyo inicio es desde mañana a las 00:00 en America/Guayaquil; el nocturno iniciado hoy se conserva completo.

## API

- `POST /api/assignments/plans/{planId}/revision`: abre o devuelve el único borrador del plan publicado, basado en su versión y estado operativo actuales. Solo editores de la Compañía.
- `DELETE /api/assignments/plans/{planId}/revision`: descarta la revisión sin alterar la publicación.
- `POST /api/assignments/assign` y `DELETE /api/assignments/{assignmentId}`: en un plan publicado requieren revisión abierta; escriben únicamente propuestas. El servidor exige inicio desde mañana y registra autor/fecha/antes/después en cada cambio.
- `POST /api/assignments/plans/{planId}/save-draft`: checkpoint de la revisión.
- `POST /api/assignments/plans/{planId}/publish`: valida de nuevo todas las propuestas, publica una versión inmutable y activa su proyección operativa atómicamente. Las propuestas que al publicar ya son de hoy/pasado no se aplican y quedan auditadas como vencidas. Si la operación cambió desde abrir el borrador, responde 409 para evitar sobrescribirla.
- `GET /api/assignments/week`: un editor ve las propuestas de su revisión; los lectores ven la publicación vigente. El DTO informa versión vigente, revisión y corte de edición. No se crean asignaciones operativas al abrir el borrador.
- `GET /api/assignments/plans/{planId}/publications`: lista versiones con autor de publicación, fecha, autor/fecha de última modificación, vigencia y estado activo.
- `GET /api/assignments/plans/{planId}/publications/{version}`: snapshot histórico inmutable, sujeto al alcance de Compañía.

La operación continúa consultando las mismas identidades de asignación. La publicación aplica únicamente diferencias de la revisión sobre esa proyección; no duplica ni renumera los identificadores a los que apuntan relevos y evidencias. Las publicaciones anteriores conservan sus snapshots.

Las coberturas de incidentes son hechos operativos explícitos del flujo existente, no edición de planificación; conservan su auditoría y generan una publicación extraordinaria. Transferencias, inactivación laboral y cambios comerciales conservan sus reglas operativas, generan publicación extraordinaria y vuelven obsoleto un borrador basado en el estado anterior. Nunca se publica silenciosamente ese borrador junto con una intervención operativa.

La migración conserva las publicaciones existentes como V1 y no cambia personal, turnos, relevos ni evidencias.

## Uso

1. En la semana publicada, elegir **Preparar Borrador desde mañana**.
2. La matriz permite editar únicamente turnos cuyo inicio esté desde el siguiente día de Ecuador. La cabecera mantiene visible la versión vigente.
3. **Guardar Borrador** conserva las propuestas sin activarlas. **Descartar Borrador** conserva la publicación y el historial de edición.
4. **Publicar Vn** revalida el conjunto, activa la nueva publicación y comunica si dejó cambios vencidos sin aplicar.
5. **Publicaciones e historial** permite consultar quién modificó, quién publicó y el contenido de cada versión en solo lectura.

El día se recalcula en la pantalla cada 30 segundos y al recuperar el foco. El servidor es quien impone el corte en cada escritura y publicación. La protección no depende del reloj del navegador.

## Validación de desarrollo — 2026-12-03

- 49 pruebas backend aprobadas sin errores ni omisiones: 10 de publicaciones (incluido HTTP con usuarios reales de prueba y migración sobre datos existentes), 3 de corte temporal, 6 de disponibilidad operacional, 10 de cambios comerciales y regresiones de personal, responsables, cobertura y sorteo.
- Las 204 migraciones, incluida V210, se aplicaron en PostgreSQL temporal aislado. La prueba de actualización conserva las asignaciones y crea V1 para publicaciones existentes. No se utilizó la base de la aplicación.
- 2 pruebas de navegador aprobadas: el Borrador conserva V1 hasta publicar V2 y se muestran los autores por separado; descarte y restricciones de lectura.
- TypeScript: `tsc --noEmit --incremental false`, aprobado.
- Postman CLI no pudo iniciarse por una política local de Private Cloud cuyo manifiesto no se puede leer. La verificación HTTP se ejecutó con RestAssured contra el backend de pruebas; no se utilizó un servicio remoto para adjudicar resultados.

Pruebas de UI: `node --test tests/assignment-publications.browser.mjs` con Vite en `UI_TEST_URL` y los parámetros `PLAYWRIGHT_MODULE`/`UI_TEST_BROWSER` que usan las demás pruebas del proyecto.

No se realizó despliegue a producción. La entrega necesita actualizar backend/frontend y aplicar V210 al desplegar.
