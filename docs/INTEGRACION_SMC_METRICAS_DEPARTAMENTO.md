# Métricas de departamento hacia SMC

Contrato provisional recibido de SMC el 27 de noviembre de 2026. Por decisión del usuario,
el departamento configurado representa **todos los puntos y compañías de la instancia**,
y el código de interconexión propuesto es `SGI_COM_SMC_0003_v001`. SMC y CORE deben confirmar
el nuevo código, dado que su documento menciona 0002 y el catálogo local ya asigna 0002 a un GET.
No se publica ni cambia el catálogo de CORE desde este desarrollo.

## Configuración

El Compose de servidor habilita por defecto el departamento Seguridad Física con todos los
puntos. Configurar la interconexión y recrear el proceso solo después de validar el binding
y la autorización en el ambiente:

```ini
SGI_SMC_DEPARTMENT_ENABLED=true
SGI_SMC_DEPARTMENT_NAME=Seguridad Física
SGI_SMC_DEPARTMENT_ALL_POINTS=true
SGI_SMC_DEPARTMENT_INTERCONNECTION_ID=SGI_COM_SMC_0003_v001
# Solo si CORE exige un interfaceId específico:
SGI_SMC_DEPARTMENT_INTERFACE_ID=
SGI_SMC_DEPARTMENT_EVERY_SECONDS=900
```

En el despliegue de desarrollo con `docker-compose.servidor.yml` y
`docker-compose.openbao-dev.yml`, definir estos valores en `.env.openbaoSGI` y pasar
ese archivo también con `--env-file .env.openbaoSGI`, como indica el comando de Compose
del proyecto. El bloque `environment` del Compose de servidor inyecta los valores en
el backend y puede prevalecer sobre `env_file`; por ello deben estar disponibles para
la interpolación de Compose. Después de cambiar las variables hay que recrear el
contenedor para que el proceso las reciba. En Compose de servidor `ENABLED` y `ALL_POINTS`
son `true` por defecto; pueden cambiarse mediante el archivo de entorno. Fuera de ese
Compose, los valores predeterminados de la aplicación permanecen deshabilitados.
El identificador de interconexión no tiene valor predeterminado: se debe configurar
`SGI_SMC_DEPARTMENT_INTERCONNECTION_ID` con el código vigente de CORE para cada ambiente.
Si el publicador está habilitado y falta ese valor, devuelve 503 sin encolar ni enviar.

El nombre debe existir exactamente en SIC_DHO/SMC. El indicador `ALL_POINTS` es una
afirmación operacional de que toda la instancia y su historia en el período pertenecen
al mismo departamento: no habilitarlo para una instancia con otros departamentos.
Si ese alcance cambia, debe implementarse un mapeo histórico; este publicador no lo infiere.

CORE debe resolver `POST .../api/v1/department-metrics`, OAuth2 client credentials y
credentialRef `vault:`; Comando exige método, ruta, OAuth2 y OpenBao antes de llamar.
El cliente M2M SMC existente debe tener autorizado el grupo `SGI_COM_SMC_0003` por IDENT;
el token en caché puede conservarse hasta su vencimiento. `SGI_M2M_CLIENT_SMC` configura
el client_id, sin incluir la clave. No se cambia ni se reutiliza la bandeja de hechos.

## Cálculo

- Período mensual calendario: primer día del mes a las 00:00 inclusivo hasta primer día del mes siguiente a las 00:00 exclusivo, zona America/Guayaquil.
- Cobertura: turnos operacionales ya iniciados en snapshots de planes publicados/cerrados,
  contados por inicio del turno y con la evidencia disponible al corte usada por el dashboard.
  Esto incluye turnos en curso para no perder los que cruzan el cierre del período. Los turnos sin
  asignación también cuentan. Si falta un snapshot necesario o no hay turnos, ambos valores son null.
- Patrullas: `expected`
  cuenta ventanas programadas iniciadas, derivadas de turnos publicados y del protocolo activo en
  cada puesto al inicio de la ventana, incluso sin agente. `completed` cuenta ventanas con al menos
  una ejecución `COMPLETA` finalizada hasta el cálculo, enlazada por turno, definición y ventana.
  El período se determina por el inicio de la ventana y se usa America/Guayaquil. La ventana debe
  quedar íntegramente dentro del turno. Si la captura histórica comenzó dentro del período, el
  cálculo comienza en `patrol_protocol_history_capture.started_at`: SMC confirmó que acepta
  el total parcial con el mismo JSON, sin campos adicionales, para el período 2026-12. Las ventanas
  iniciadas antes de la captura se excluyen. No se reconstruye el alcance anterior a V212. Si la
  captura aún no ha empezado al momento del cálculo o los turnos no se pueden reconstruir, los
  valores permanecen null. Cada revisión reemplaza el agregado completo en SMC: deben incluirse
  también las demás métricas actuales. La revisión debe ser mayor a la última aceptada por SMC.
- Novedades: incidentes, hallazgos y vulnerabilidades de Operador con estados CONFIRMED,
  APPROVED o FINALIZED por fecha del hecho; FINALIZED es cerrado. Se excluyen reportes de
  notificaciones de consola (`source=SGI_COMANDO`) y descartados. Si no hay elegibles, null.
- Respuesta: alarmas de pánico reconocidas, activadas en el período, con tiempo no negativo;
  suma de minutos desde activación a reconocimiento. Sin alarmas válidas ambos valores son null.
  No se excluyen falsas alarmas sin una clasificación estructurada.
- La configuración ALL_POINTS y la completitud del historial deben verificarse antes de usar
  los agregados; sin esa validación no puede afirmarse la calidad histórica en producción.

Ejemplo ilustrativo del cuerpo, con patrullas no disponibles:

```json
{
  "eventId": "<uuid-generado>",
  "department": "<nombre-configurado>",
  "periodId": "2026-11",
  "revision": 1,
  "calculatedAt": "2026-11-27T15:00:00Z",
  "coverage": {"expected": 40, "covered": 37},
  "patrols": {"expected": null, "completed": null},
  "novelties": {"required": 42, "closed": 38},
  "response": {"events": 25, "totalMinutes": 310.0},
  "correlationId": "<uuid-generado>"
}
```

Los números son únicamente de ejemplo. El cuerpo real se conserva en `payload_json`.

## Publicación y trazabilidad

Con la bandera habilitada se evalúa el período abierto cada 15 minutos por defecto. Se crea
una revisión nueva cuando cambian los totales o empieza un nuevo día; reintentos conservan
eventId, revisión y contenido. Solo se crea otra revisión después de confirmar la anterior.
Adicionalmente se intenta un ciclo a las 23:59 del último día del mes, hora de Ecuador, configurable con
`sgi.smc.department.final-cron`. Esto no garantiza la entrega si el servicio está caído,
otro ciclo sigue en curso o las dependencias no responden antes del corte.
El valor predeterminado Quartz es `0 59 23 L * ?`; una variable `SGI_SMC_DEPARTMENT_FINAL_CRON`
definida en el servidor tiene prioridad y debe actualizarse para evitar conservar el corte anterior.
El cambio de período afecta revisiones existentes con el mismo `periodId`: antes del despliegue,
conciliar con SMC los límites calendario, las revisiones ya aceptadas y las entregas pendientes.
La bandeja `smc_department_delivery` contiene payload, revision, intentos, error y recibo.
La aceptación exige HTTP 200/201, accepted=true, smcMetricId y revisión coincidente.
Los 400/404/409 y demás 4xx no recuperables quedan REJECTED para revisión, sin modificar
automáticamente la revisión remota. Los 401/403/408/429, 5xx y errores de transporte se
reintentan. Cuando el período deja de estar abierto, lo pendiente pasa a REJECTED con
`PERIOD_CLOSED`. Las caídas o retrasos de la aplicación pueden impedir una última revisión
inmediatamente antes del corte; no se prometen correcciones tras congelamiento.

Roles directivos autorizados pueden consultar `GET /api/v1/integrations/smc/department-metrics/deliveries`
y ejecutar un ciclo con `POST /api/v1/integrations/smc/department-metrics/publish`, sin body.
Tras registrar el nombre faltante en SMC, `POST /api/v1/integrations/smc/department-metrics/deliveries/{eventId}/retry`
reencola únicamente `HTTP_404:DEPARTMENT_NOT_FOUND` del período actual, con el mismo payload.
Un 409 de revisión requiere conciliar con SMC; no se corrige ni se reencola automáticamente.
El POST responde enabled, busy, enqueued y attempted; attempted no significa aceptado.
La configuración y las credenciales reales, así como el comportamiento en DEV con SMC,
deben verificarse en conjunto con CORE, IDENT y SMC.
