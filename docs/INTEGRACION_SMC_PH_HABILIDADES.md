# Recepción de PH de habilidades desde SMC

SMC envía un POST por agente a `/api/v1/integrations/smc/skill-points`, con las ocho habilidades del contrato SMC-002 v0.5. El índice de desempeño usa su integración independiente.

## Configuración

- Configurar en Comando `SGI_SMC_SKILL_POINTS_INTERCONNECTION_ID=SMC_SGI_COM_0002_v001`. La variable se pasa al contenedor mediante `docker-compose.servidor.yml`; debe definirse en el entorno utilizado por Compose y recrearse el backend para aplicarla.
- Registrar y activar en CORE la interconexión SMC → SGI_COM, la interfaz POST y la URL del endpoint del ambiente. SMC resuelve la dirección en CORE.
- En IDENT habilitar al cliente de servicio de SMC para la audiencia `SGI_COM` y el grupo `SMC_SGI_COM_0002`. SMC gestiona su credencial en OpenBao.
- La base de Comando debe aplicar la migración V246 y tener asociada la persona al empleado en `employee_operational_snapshot` para la instancia correspondiente.

SMC envía las cabeceras `Authorization: Bearer …`, `Content-Type: application/json`, `X-Interconnection-Id` con el valor configurado, `X-Contract-Version: v1`, `Idempotency-Key` y `X-Correlation-Id`; las dos últimas deben coincidir con el `eventId` del cuerpo.

## Persistencia y reintentos

`smc_skill_points_event` conserva el cuerpo de cada evento y si se aplicó. `smc_skill_points_current` conserva el último cálculo por instancia y persona. Los valores de `ph` e `impulses` se guardan como números JSON, sin convertirlos a una columna de un decimal.

Un reintento idéntico del mismo `eventId` devuelve 200 sin duplicar. Un evento nuevo devuelve 201; si es anterior al último cálculo, se conserva como histórico sin reemplazarlo. Reutilizar un `eventId` con otro cuerpo devuelve 409. Un cálculo distinto con la misma fecha del vigente también devuelve 409. Si no existe la persona devuelve 404 y SMC no lo reintenta automáticamente; debe corregirse el vínculo y coordinar el reenvío.

El `personId` se vincula con `persona_id` de Comando. El `employeeId` opcional recibido se conserva en el cuerpo original; el empleado local se resuelve por persona e instancia. No se reemplaza `employee_skill_snapshot`: incorporar estos valores a pantallas o asignaciones requiere definir su uso y evitar redondear los PH.

## Consultas

```sql
SELECT event_id, persona_id, employee_id, cutoff_date, calculated_at,
       applied, received_at, payload
FROM smc_skill_points_event
ORDER BY received_at DESC;

SELECT persona_id, employee_id, cutoff_date, period_id, calculated_at,
       event_id, skills
FROM smc_skill_points_current
ORDER BY updated_at DESC;
```

Un evento con `applied = false` puede ser anterior al cálculo vigente; compárese su `calculated_at` con la tabla actual. La recepción y el uso en pantallas deben validarse por separado.
