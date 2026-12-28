# Sorteo de puestos por grupo (CMD-12)

Un sorteo es un grupo con nombre que reúne puestos de uno o varios puntos del mismo cliente y Compañía. Reemplaza la configuración por punto. Se administra en Servicios → Configuración del punto → Puestos y lo ejecuta solo el programador, una vez por grupo y día.

## Reglas

- Un puesto está en un solo sorteo, activo o inactivo (`ux_position_draw_group_post`). Se libera únicamente al retirarlo del sorteo.
- Un sorteo nace inactivo. Para activarlo o reactivarlo necesita al menos dos puestos activos. A uno inactivo se le pueden retirar todos los puestos: es la forma de liberarlos. Queda en «Sorteos sin puestos», visible desde cualquier punto del mismo cliente y Compañía, con su historial y resultados (decisión de Rubén, 22-dic-2026).
- **Vigencia de un cambio:** agregar o retirar puestos, o activar, aplica desde el siguiente día operativo del grupo: el próximo día cuyo primer turno aún no empieza (`effective_after`). Si el primer turno de hoy ya empezó, no se sortean solo los turnos restantes; aplica desde mañana (decisión de Rubén, 22-dic-2026). Cambiar el nombre no mueve la vigencia. Un día ya resuelto no se repite.
- **Compatibilidad (decisión de Rubén, 22-dic-2026):** dos puestos son compatibles si comparten un código de turno vigente (`post_shift_template.shift_code`, el que envía SIC: Comercial) en al menos un día de la semana. Se compara el código, no el nombre ni las horas. Sin ningún par compatible el sorteo se guarda inactivo y no se puede activar; uno activo tampoco se puede editar hasta quedar así. Con compatibilidad parcial se activa e informa los puestos sin compatible. Un sorteo que ya estaba activo y deja de ser compatible (migración o cambio en SIC) sigue activo y lo avisa.
- El día sortea solo los subgrupos compatibles. `shift_draw.omitted_json` (`V255`) guarda los puestos y turnos sin intercambio y su motivo; se ven en el historial del sorteo y en Asignaciones → Sorteo.
- Se dispara `sgi.draw.lead-minutes` (75 por defecto) antes del primer turno del día entre todos los puestos del grupo.
- Si un puesto pasa de un sorteo a otro el mismo día, su turno ya sorteado no se vuelve a sortear.
- Un puesto o punto inactivo, o un punto que cambió de cliente o Compañía, conserva la reserva pero no participa.
- Solo cambia el agente efectivo (`actual_employee_id`). No cambian `employee_id`, turnos, plan ni los demás días.
- La elegibilidad es la misma que bloquea una asignación manual: Compañía, empleo activo, rol, traslado, indisponibilidad y cruces. TIER, habilidades y acreditación no bloquean hoy en Asignaciones y tampoco aquí.
- Un turno ya sorteado queda fuera de la proyección de 56 días (`AssignmentResource.loadProjection`): guardar o publicar no lo devuelve al agente planificado. Un cambio manual o una cobertura de Consola posterior sí lo reemplaza.

## API (`/api/position-draws`)

| Método y ruta | Uso |
|---|---|
| GET `/points/{pointId}/groups` | `groups`: sorteos con puestos del punto; `withoutPosts`: los del cliente sin puestos; `canEdit` |
| GET `/points/{pointId}/eligible-posts` | Puestos del cliente y su reserva |
| POST `/groups` | Crear |
| GET, PUT `/groups/{id}` | Detalle; editar nombre y puestos con `expectedVersion` |
| PATCH `/groups/{id}/enabled` | Activar o desactivar con motivo |
| GET `/groups/{id}/history` | Historial |
| GET `/groups/{id}/draws` | Últimos 30 días resueltos, con puestos omitidos y motivo |
| GET `/plans/{planId}` | Resultados del plan; agrega `groupId`, `groupName` y los puntos de cada entrada. `pointId` es null si el sorteo abarca varios puntos |

Puesto ya reservado o versión desactualizada: 409. `PUT /points/{pointId}/config` responde 410; los GET de configuración por punto se retiraron. La API del cliente (IF03) conserva su contrato: una fila por punto de destino visible, sin origen ni otros puntos.

## Despliegue

`V254` convierte cada configuración por punto en un sorteo con sus mismos puestos, estado, versión, autoría e historial, y vincula los resultados existentes, de modo que un día ya sorteado no se repite. Una configuración activa con menos de dos puestos vigentes entra inactiva y lo anota en su historial. Antes del pase, revisar:

```sql
select c.point_id, c.enabled, count(po.id) as vigentes, count(*) filter (where dp.id is not null and po.id is null) as fuera_del_punto
from point_draw_config c
left join point_draw_post dp on dp.point_id=c.point_id and dp.instance_country_id=c.instance_country_id
left join post po on po.id=dp.post_id and po.point_id=c.point_id
group by 1,2 having (c.enabled and count(po.id)<2) or count(*) filter (where dp.id is not null and po.id is null)>0;
```

No desplegar con nodos de la versión anterior activos: esa versión no puede registrar resultados sobre el esquema nuevo.

**Si algo falla:** desactivar los sorteos (`update position_draw_group set enabled=false`) detiene el motor sin tocar asignaciones ni resultados; corregir hacia adelante. No volver al binario anterior sin un script de reversa: con `repair-at-start`, Flyway marcaría `V254` como eliminada y volvería a ejecutarla después.
