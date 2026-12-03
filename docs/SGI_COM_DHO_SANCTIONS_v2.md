# SGI:Comando → SIC:DHO — registroComando v2

## Reemplazante del sancionado — 2026-12-03

El request de sanciones v2 agrega `reemplazantePersonaId`, entero positivo o `null`. Identifica a la persona que reemplaza al sancionado mediante su `personas.id` de DHO. No es el emisor ni el aprobador de la sanción.

Se conserva la interconexión `SGI_COM_SIC_DHO_0001_v001`, interfaz `SGI_COM_SIC_DHO_0001_IF01`, binding de `POST /ops.api.dho/ws/sgi/empresa/sancion/registroComando`, credencial y respuesta actuales. CORE resuelve el destino y la versión de cabecera; v2 identifica el formato del cuerpo y no cambia automáticamente `X-Contract-Version`. El flujo se activa con `operational_setting: sanction.dho_v2.enabled`.

Ejemplo ilustrativo del request, sin fotografías:

```json
{
  "eventId": "710f10f0-2c76-4bbd-bbac-343ac2c3b123",
  "sanctionId": "ea798de6-a978-4f22-9b54-9208258c4145",
  "instanceCountryId": "398233d2-293a-4709-ac30-b74c4269e22d",
  "origen": "INCIDENTE",
  "origenId": "629b193e-0cd3-45b3-8ee3-85133bdcd3b1",
  "personaId": 8665,
  "employeeId": "b91f4a5e-0d34-3af5-8fbc-d6bd1f345561",
  "reemplazantePersonaId": 9021,
  "punto": "Hospital Regional",
  "puesto": "Garita principal",
  "cliente": "Ministerio de Salud",
  "compania": "URRACA",
  "criticidad": "LEVE",
  "observacion": "Incumplimiento de las disposiciones del puesto.",
  "infraccionFecha": "2026-12-03T15:00:00Z",
  "emitterPersonaId": 12345,
  "aprobadorPersonaId": null,
  "aprobacionFecha": null,
  "impugnable": true,
  "impugnacionVence": null,
  "syncFecha": "2026-12-03T15:05:00Z",
  "evidencias": []
}
```

## De dónde se obtiene

1. Para origen `INCIDENT`, SGI lee el incidente finalizado por `origenId` y el mismo tenant.
2. Obtiene `replacementEmployeeId` del JSON persistido. Deben existir `coverageAssignmentId` y `targetShiftId`, con una asignación de cobertura del mismo tenant y turno.
3. Comprueba que la sanción corresponda al empleado reemplazado. Los incidentes nuevos conservan `coverageReplacedEmployeeId`, capturado por el backend antes de aplicar la cobertura; no se acepta ese campo desde el cliente. En incidentes anteriores que no tienen ese dato se utiliza el empleado original planificado de la asignación de cobertura.
4. Resuelve el `persona_id` del reemplazante en `employee_operational_snapshot`, dentro del mismo tenant. El UUID interno no se envía en el campo nuevo.

El campo se envía explícitamente como `null` si no hay reemplazo confirmado, no corresponde al sancionado, faltan identificadores, el reemplazante no tiene persona DHO válida, coincide con el sancionado o la sanción procede de supervisión/sistema. Un incidente con varios colaboradores no copia el reemplazante a todas sus sanciones.

## Persistencia, reintentos y compatibilidad

V206 agrega `sanction.replacement_persona_id` nullable y `sanction.replacement_resolved` con valor inicial `false`. Al preparar el primer envío se resuelve y guarda el valor dentro de la transacción de reserva, antes de llamar a DHO. También se marca resuelto cuando el resultado es `null`. Los reintentos mantienen ese valor y no vuelven a tomar al ocupante actual del puesto ni un identificador que haya cambiado posteriormente.

La migración no cambia estados ni reencola sanciones ya enviadas. Las sanciones pendientes anteriores se resuelven al preparar su siguiente envío. No se modifican las reglas de cobertura/ADELANTO, aprobación, evidencias ni respuesta de DHO. El formato legado por lote (`employees`) permanece igual; el nuevo campo pertenece al request v2 por sanción.

DHO debe admitir `reemplazantePersonaId` como campo opcional y nullable en su receptor v2. No se ha desplegado ni realizado una llamada real a DHO como parte de esta modificación.

## Validación local

49 pruebas aprobadas, sin fallos, errores ni omisiones; Maven `BUILD SUCCESS`, exit code 0. Incluyen 6 casos nuevos con PostgreSQL real: asociación con el empleado cubierto, instantánea del empleado efectivo, ausencias y datos inválidos, aislamiento por tenant/turno, `null` explícito y persistencia estable del valor o `null` para reintentos. También se ejecutaron las regresiones de contrato, flujo, evidencias, permisos de cobertura y reintentos de sanciones.

Selección Maven: `-Dtest=SanctionIncidentReplacementTest,SanctionFlowTest,SanctionDeliveryRecordTest,SanctionDeliveryRetryTest,IncidentSanctionV2Test,IncidentSanctionContractTest,IncidentCoverageRolePolicyTest,IncidentSanctionEvidenceTest`. Ejecución en copia aislada de la rama más los cambios de este feature, con Java 25 y base `sgi_comando_sanction_replacement_test_20261203`. La migración V206 queda pendiente de aplicar en los ambientes de ejecución.
