# Índice de desempeño SMC → SGI Comando

Contrato SMC_SGI_COM_0001_v001 v1: `POST /api/v1/integrations/smc/performance-index`.
Requiere token de IDENT con audiencia SGI_COM y grupo SMC_SGI_COM_0001; Comando comprueba
que la instancia del cuerpo y, si existe, la del token coincidan con su contexto local.
Las cabeceras `Idempotency-Key` y `X-Correlation-Id` deben ser iguales a `eventId`;
`X-Interconnection-Id` debe ser `SMC_SGI_COM_0001_v001` y `X-Contract-Version` ser `v1`.
El ID esperado puede ajustarse mediante `SGI_SMC_INDEX_INBOUND_INTERCONNECTION_ID` por ambiente.

Se busca al empleado por instancia y `personId` (persona_id), no por nombre ni correo.
Si `employeeId` se incluye debe corresponder al mismo empleado. Los eventos recibidos se
registran en `smc_performance_index_event` con el valor original de 0 a 100. El valor vigente
se guarda en `employee_operational_snapshot.id_score`, dividiendo por 10 exactamente para
conservar la escala 0–10 de las reglas TIER existentes. Las asignaciones ya guardadas tienen
su propia instantánea y no se reescriben. El detalle diario que SMC no transmite no se infiere.

Un evento nuevo devuelve 201 (`APPLIED` o `STALE`); una repetición idéntica devuelve 200
(`DUPLICATE`). Un evento más antiguo se audita pero no cambia el valor vigente. Un `eventId`
reutilizado con contenido diferente, un `employeeId` que no coincide o dos eventos nuevos
con idéntica fecha de cálculo y resultados diferentes generan 409; un agente sin vínculo local genera 404. SMC no
reintenta automáticamente esos errores: requieren revisión y reenvío. La implementación no
garantiza recepción hasta que CORE, IDENT y OpenBao estén configurados y se pruebe en DEV.
