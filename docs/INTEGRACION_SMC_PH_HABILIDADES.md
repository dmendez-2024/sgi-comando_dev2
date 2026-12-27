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

El `personId` se vincula con `persona_id` de Comando. El `employeeId` opcional recibido se conserva en el cuerpo original; el empleado local se resuelve por persona e instancia. Recurso Humano y Asignaciones leen directamente `smc_skill_points_current`, con vínculo de instancia, persona y empleado. No usan ni rellenan `employee_skill_snapshot`. Los PH conservan hasta tres decimales, incluido el cero.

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

## Consumo en Recurso Humano y Asignaciones

`skillsSource` informa sistema, eventId, cutoffDate, periodId y calculatedAt. La búsqueda por habilidad y sus rangos se aplica sobre PH vigentes; CSV y ficha muestran los mismos valores. Un colaborador sin evento válido conserva habilidades vacías, sin inventar ceros.

Los ocho mínimos del IC provienen de `post_operational_config` en estado CONFIGURED; no hay fallback a `post_skill_requirement`. Cada habilidad SMC se relaciona por nombre, independientemente del orden recibido. IC = 100 × Σ min(PH, mínimo) / Σ mínimos, con aritmética decimal y redondeo final a un decimal. Un excedente no compensa otra habilidad. Sin PH completos o configuración válida, IC es null.

El detalle de compatibilidad devuelve `ic` actual, `recordedIc` guardado y `calculationStatus` (CALCULATED, MISSING_SMC, MISSING_POST_CONFIG, NOT_APPLICABLE). No reescribe asignaciones publicadas al recibir un evento. Al asignar y publicar turnos abiertos se guarda `compatibility_evidence_json` (V257), con PH exactos, evento, mínimos, configuración y momento de evaluación; las publicaciones versionadas conservan esa evidencia. Las asignaciones históricas anteriores quedan sin evidencia, sin rellenarlas con datos actuales.

### Verificación en Docker local — 23/12/2026

- V257 aplicada; backend listo en localhost:8080 y frontend publicado en localhost:5173.
- 56 pruebas de backend verificadas (incluido el reintento de las cuatro pruebas de persistencia RRHH tras actualizar la expectativa de disponibilidad sin corte); 19 pruebas frontend correctas; TypeScript y build correctos.
- Base existente: 1.970 perfiles SMC, 1.968 con vínculo coincidente de instancia/persona/empleado; los dos restantes se excluyen. No se cargaron datos de demostración en desarrollo.
- API RRHH: 2.198 colaboradores activos; ficha RRHH y ficha de Asignaciones devuelven los mismos ocho PH y eventId. Sin evento, habilidades vacías y fuente null.
- Navegador: ficha con PH 0,001 y 0,005; filtro Patrullas operativas Desde=Hasta=0,001 devuelve dos colaboradores. CSV descargado: dos filas, 44 columnas, PH exactos, fuente SMC, corte 2026-12-23 y evento por fila.
- Compatibilidad de una asignación existente con PH positivos: IC=0,5 %, coincidente entre SQL independiente, API y recálculo de los ocho pares PH/mínimo; mínimos coincidentes con el detalle del puesto. El IC registrado previo sigue null cuando nunca se había calculado.
- La construcción estándar del frontend en Docker falló durante npm install; el despliegue local empaqueta en Nginx el dist compilado y verificado con VITE_BASE_PATH=/ y VITE_API_URL=http://localhost:8080. No se cambió el Dockerfile del proyecto.
