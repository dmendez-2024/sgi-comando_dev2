# Socket (cm-socket) y chat: cómo los usa SGI Comando

Actualizado: 1 de diciembre de 2026. Repositorio: `sgi-comando_dev`, rama `robertoSgiComandoDev`.

Este documento reemplaza las versiones anteriores (9 de noviembre de 2026). La primera describía un cliente WebSocket saliente con `publish`/`ack` (`SocketClient`, `SocketProtocol`, canal `sgi-opr.employee.<UUID>`); **ese diseño ya no existe en el código**. Hoy Comando publica por REST al gateway cm-socket y la app SGI Operador es la única que abre el WebSocket.

Diseño completo del chat: [PLAN_COMUNICACION_AGENTES.md](PLAN_COMUNICACION_AGENTES.md) e [INTEGRACION_COMUNICACION_WEB.md](INTEGRACION_COMUNICACION_WEB.md). Chat de Punto desde SGI Cliente: [PLAN_COMUNICACION_SGI_CLIENTE.md](PLAN_COMUNICACION_SGI_CLIENTE.md) y [CLIENT_API_V1.md](CLIENT_API_V1.md).

---

## 1. Resumen

| Pieza | Qué hace |
|---|---|
| **cm-socket** (gateway) | Enruta por canal. No autentica publicaciones ni guarda mensajes. La app se conecta por WebSocket a `wss://…/dev.socket/ws?channels=persona.<personaId>`. |
| **Comando → cm-socket** | `POST <base>/api/v1/publish` por HTTP (`SocketPublisher`). Sin conexión persistente, sin CORE ni Interconexiones. |
| **cm-socket → Comando** | Reenvía el ACK de la app a `POST /api/internal/socket/acks` (`SocketAckResource`). |
| **Push FCM** | Además del socket, Comando manda un push de solo datos al topic `persona.<personaId>` cuando el gateway acepta (app en segundo plano o cerrada). |
| **REST de SGI Operador** | Sincronización y recibos autenticados con IDENT. Es la vía confiable: el socket y el push son de mejor esfuerzo. |
| **Web de Comando** | No abre WebSocket. Se actualiza por polling (10 s en OBSINT, 15 s en Comunicación). |

Hay **dos productores** de mensajes que comparten socket, push y endpoint de ACK, pero tienen tablas, colas y reglas propias:

| | Consola OBSINT | Comunicación (chat) |
|---|---|---|
| Quién envía | Monitorista desde una tarea OBSINT | Usuarios web de Comando (9 roles) y, por el Punto, SGI Cliente |
| Evento del socket | `obsint.mensaje` | `com.mensaje`, `com.leido`, `com.conversacion` |
| Sala en la app | **Monitor Consola** | **Cajamarca P.S.** (unidireccional) y conversaciones 1 a 1 |
| ¿El agente responde? | No (`replyAllowed=false`) | Sí, en conversaciones bidireccionales y solo en turno |
| Tablas | `obsint_agent_message`, `obsint_agent_message_recipient` | `communication_message`, `communication_conversation`, `communication_chat_message`, `communication_attachment`, `communication_room` |
| Cola / despacho | `ObsintMessageDispatcher` | `CommunicationDispatcher` |
| Vencimiento | PENDING → FAILED/EXPIRED a los 30 min | No vence: tras 24 h deja de reintentar el socket y queda para la sincronización |
| Sincronización en la app | 0033 / 0034 / 0037 | 0040 – 0046 |

---

## 2. Cómo se usa el socket

### 2.1 Canal

Siempre **un canal por persona**: `persona.<persona_id>`, con `persona_id` de `employee_operational_snapshot` (DHO/IDENT). No se usa el UUID `employee_id` ni canales de grupo. Un envío a N agentes produce N publicaciones independientes. Prefijo configurable con `SGI_SOCKET_CHANNEL_PREFIX` (`persona.`); `SocketConfig.channelFor(personaId)` arma el canal.

Si el empleado no tiene `persona_id`, su fila queda FAILED con `NO_PERSONA_LINK` y los demás destinatarios siguen.

### 2.2 Publicación (`socket/SocketPublisher`)

```text
POST https://apps.cajamarca.ec/dev.socket/api/v1/publish
Content-Type: application/json

{ "id": "<uuid de la fila>", "source": "sgi-comando",
  "channel": "persona.9428", "event": "obsint.mensaje | com.mensaje | com.leido | com.conversacion",
  "payload": { ... } }
```

- `id` es el UUID de la fila de destino (`obsint_agent_message_recipient.id` o `communication_chat_message.id`). Es estable entre reintentos y es el que vuelve en el ACK; la app debe deduplicar por él.
- No se envía `Authorization`. El gateway debe tener habilitado `source=sgi-comando`.
- `SGI_SOCKET_URL` es la **base HTTP/HTTPS** del gateway, sin `/ws`, sin query ni credenciales. La URL `wss://…/ws?channels=…` es la del receptor (app o Postman) y no sirve como configuración de Comando.

| Respuesta del gateway | Resultado | Efecto en la fila |
|---|---|---|
| 2xx (normalmente 202) | `ACCEPTED` | SENT; guarda `localRecipients` si viene. Dispara el push. Con `localRecipients=0` también queda SENT: la app lo recibirá por sincronización. |
| 400 | `REJECTED` | FAILED con `SOCKET_400: <motivo>` (recortado a 150 caracteres). |
| Otro HTTP, timeout, error de red | `UNAVAILABLE` | Sigue PENDING, `attempts+1`, reintento con backoff 5 s, 10 s, 20 s… hasta 300 s. |

Los avisos `com.leido` y `com.conversacion` se publican con un UUID nuevo, sin cola ni push: si fallan, la app los recupera en la siguiente sincronización.

### 2.3 Despacho (cola persistente)

Común a ambos despachadores:

1. La fila PENDING **es** la cola (no se usa `outbox_event`). Mensaje y filas se guardan en la misma transacción.
2. Un evento CDI `AFTER_SUCCESS` despierta el despacho justo después del commit; además corre un `@Scheduled` cada 5 s (`SGI_SOCKET_DISPATCH_EVERY` / `SGI_COMMUNICATION_DISPATCH_EVERY`).
3. Cada fila se toma con `FOR UPDATE SKIP LOCKED` en una transacción nueva (seguro con varias réplicas). Lotes de 50.
4. Se publica al socket; si es `ACCEPTED`, se envía el push FCM en la misma transacción.
5. Se recalcula el estado agregado del envío.

Diferencias:

- **OBSINT**: antes de despachar, vence las PENDING de más de 30 min (`FAILED / EXPIRED`). El payload incluye `taskId`, `pointId`, `postId`, nombres actuales de Punto y Puesto, `roomId` y `from` = nombre de la sala.
- **Comunicación**: no vence. Pasadas `SGI_COMMUNICATION_SOCKET_RETRY_TTL_HOURS` (24 h) deja de reintentar (`next_attempt_at=null`, `last_error=SOCKET_RETRY_EXPIRED`) pero **sigue PENDING** y la app lo obtiene por la 0041. Solo despacha si `SGI_COMMUNICATION_ENABLED` y `SGI_SOCKET_ENABLED` están en true.

### 2.4 ACK del socket (`socket/SocketAckResource`)

La app envía su ACK por el WebSocket (`{"type":"ack","ref":"<id>","source":"sgi-comando","channel":"persona.<id>","status":"DELIVERED|READ|REJECTED"}`) y cm-socket lo reenvía a Comando:

```json
POST /api/internal/socket/acks
{ "messageId": "<id de la fila>", "channel": "persona.9428", "status": "READ",
  "connectionId": "…", "at": "2026-12-01T17:01:00Z" }
```

Enrutamiento: primero busca el id en `obsint_agent_message_recipient`; si no existe, en `communication_chat_message` (solo salientes). En ambos casos exige que `channel` sea exactamente `persona.<persona_id>` de la fila.

| Condición | Respuesta |
|---|---|
| Socket apagado | 404 |
| `SGI_SOCKET_ACK_TOKEN` configurado y `X-Socket-Ack-Token` ausente o distinto (comparación en tiempo constante) | 401 |
| `SGI_SOCKET_ACK_ALLOWED_IPS` configurado y la IP remota real no coincide (no se confía en `X-Forwarded-For`) | 403 |
| Id inválido o inexistente | 404 |
| Canal distinto al de la fila | 409 |
| Estado distinto de DELIVERED/READ/REJECTED | 400 |
| Recibo válido, también repetido | 204 |

Sin IPs ni token, el endpoint acepta cualquier origen y se advierte al arrancar. En servidores hay que configurar al menos las IPs del gateway. El ACK por socket queda con vía `SOCKET_ACK`; no prueba la identidad del agente (el socket no autentica).

### 2.5 Presencia y salud

- `SocketPresence.online(personaId)` → `GET <base>/api/v1/presence/persona.<id>`, timeout 2 s, caché 15 s. Es informativo (indicador "en línea" en la Consola); si falla, devuelve vacío y nunca bloquea el envío. Se apaga con `SGI_SOCKET_PRESENCE_ENABLED=false`.
- Salud: grupo `socket` (`/q/health/group/socket`) con `enabled`, `reachable` (`GET <base>/q/health/ready`, caché 30 s), `url` y `lastPublishOk`. Apagado = UP. No participa en readiness.
- Métricas: `sgi_socket_publish_total{result=accepted|rejected|unavailable}`, `sgi_socket_last_publish_ok`, `sgi_push_send_total{result=sent|failed}`. Los logs nunca incluyen texto ni payload.

### 2.6 Push FCM (`push/PushPublisher`)

- Se envía una vez por fila, **solo cuando el gateway aceptó** la publicación. Requiere `SGI_SOCKET_ENABLED=true` y `SGI_PUSH_ENABLED=true`.
- Topic `persona.<persona_id>` (mismo nombre que el canal). Mensaje de solo datos, `android.priority=HIGH`. `data`: `event`, `channel`, `recipientId` (id de la fila), `roomId` y `payload` (el mismo JSON del socket).
- TTL: 30 min en OBSINT (`SGI_SOCKET_MESSAGE_TTL_MINUTES`), 24 h en Comunicación (`SGI_COMMUNICATION_PUSH_TTL_HOURS`).
- Mejor esfuerzo: un fallo solo queda en `push_sent_at` / `push_error` (migración V127 para OBSINT; columnas propias en V152 para Comunicación). Proyecto Firebase `sgi-operador-bae31`, cuenta de servicio vía `SGI_PUSH_CREDENTIALS_PATH` o `SGI_PUSH_CREDENTIALS_JSON`.

---

## 3. Proceso del chat

### 3.1 Salas que ve el agente en SGI Operador

| Sala | `communication_room` | Origen | Lista |
|---|---|---|---|
| **Cajamarca P.S.** | `code=COMANDO_DIFUSION`, `source=COMANDO_BROADCAST`, `sort_order=0` (V152, renombrada en V162) | Mensajes unidireccionales (anónimos) de Comunicación | 0040, fija primero |
| **Monitor Consola** | `code=MONITOR_CONSOLA`, `source=OBSINT_CONSOLE`, predeterminada (V125) | Consola OBSINT | 0037, solo para Agente de Seguridad |
| Conversaciones 1 a 1 | `communication_conversation` | Comunicación bidireccional | 0040 |

`CommunicationRooms` crea la sala si falta en la instancia, sin duplicarla.

### 3.2 Flujo A — Consola OBSINT → agente (unidireccional)

```text
Monitorista (Consola OBSINT)
  POST /api/obsint/tasks/{taskId}/messages  {text, target: POINT | AGENTS, employeeIds?}
        │
        ├─ Socket apagado → TEST (sin destinatarios, sin envío)
        └─ Socket encendido
             ├─ POINT sin agentes en turno → FAILED / NO_AGENT_ON_SHIFT
             └─ obsint_agent_message (sala Monitor Consola) + 1 recipient PENDING por agente
                    │ ObsintMessageDispatcher
                    ▼
             publish obsint.mensaje → persona.<id>   (+ push FCM si ACCEPTED)
                    │
   App: muestra en "Monitor Consola", ACK por socket (SOCKET_ACK)
        y/o POST /api/v1/operator/messages/{recipientId}/receipt (OPERATOR_API)
                    │
   Consola: GET /api/obsint/tasks/{taskId}/messages cada 10 s mientras haya PENDING/SENT/DELIVERED
```

- **Destinatarios** (`ObsintAgentRecipients.onShift`): asignaciones no REMOVED en Puestos del Punto de la consigna con turno `starts_at <= ahora < ends_at`, empleado efectivo (`actual_employee_id` o `employee_id`), misma instancia, deduplicado por empleado. `AGENTS`: máximo 50, todos deben estar en turno (si no, 400 antes de guardar).
- **Remitente visible**: el nombre de la sala (`Monitor Consola`). El cargo del monitorista queda en `sender_role` solo para auditoría; nunca su nombre ni usuario.
- **Estado agregado**: el menor avance entre los destinatarios no fallidos (READ > DELIVERED > SENT > PENDING); FAILED solo si todos fallan.
- **Recibos** (`ObsintMessageReceipts`): idempotentes, no retroceden; READ completa DELIVERED; un FAILED/EXPIRED puede recuperarse con un recibo posterior; REJECTED (solo por socket) marca `app_rejected_at` sin cambiar el estado; fechas más de 5 min en el futuro se reemplazan por la hora del servidor.
- **APIs de la app**: 0033 `GET /api/v1/operator/messages?since=` (ventana de 24 h), 0034 `POST /api/v1/operator/messages/{recipientId}/receipt`, 0037 `GET /api/v1/operator/messages/rooms`.

### 3.3 Flujo B — Comunicación web → agentes/supervisores

Pantalla **Operaciones › Comunicación** (`CommunicationResource`, `/api/communication`, W01–W16). Roles: PRESIDENTE, GERENCIA_GENERAL, DIRECTOR_OPERACIONES_LATAM, DIRECTOR_OPERACIONES_NACIONAL, DIRECTOR_NACIONAL, DIRECTOR_ZONAL, JEFE_REGIONAL, COORDINADOR_COMPANIA, ASISTENTE_COORDINACION. Bandera `SGI_COMMUNICATION_ENABLED`.

**1. Redactar y enviar (W05 adjuntos, W06 envío)**

```text
POST /api/communication/messages   Idempotency-Key = clientRequestId
{ clientRequestId, companyId, target: ALL | FILTER | AGENTS, filter?, employeeIds?,
  mode: ONE_WAY | TWO_WAY, text?, attachmentIds? }
```

- Destinatarios (`CommunicationRecipients`): empleados activos de la compañía con rol Agente de Seguridad o Supervisor de Seguridad, con su turno de referencia (`CommunicationShifts`: vigente, si no el próximo, si no el último). Máximo 500 por envío.
- Se crea **1** `communication_message` (el "Enviar") y **N** `communication_chat_message` OUT (una por empleado). Cada fila pertenece a la conversación (dueño = usuario web, empleado), que se crea si no existe.
- `ONE_WAY` (solo roles de `SGI_COMMUNICATION_ONE_WAY_ROLES`: PRESIDENTE, GERENCIA_GENERAL): la fila va a la sala **Cajamarca P.S.**, `visible_to_agent=false`, y el payload **no lleva remitente ni `conversationId`** (anonimato).
- `TWO_WAY`: la fila es visible en la conversación 1 a 1; la conversación pasa a `agent_visible=true` y se reabre si estaba cerrada.
- Límites: 500 caracteres, 5 adjuntos, imagen 5 MB (jpeg/png/webp), archivo 20 MB (pdf/docx/xlsx). Adjuntos en MinIO (`SGI_STORAGE_COMMUNICATION_BUCKET`).
- Idempotente: el mismo `clientRequestId` devuelve el resultado original.

**2. Entrega** — `CommunicationDispatcher` publica `com.mensaje` en `persona.<id>`, con push si el gateway acepta:

```json
// TWO_WAY
{ "messageId":"…", "type":"DIRECT", "conversationId":"…", "direction":"OUT",
  "from":"Apellido. I • Cargo", "text":"…", "sentAt":"…", "status":"PENDING",
  "deliveredAt":null, "readAt":null, "replyAllowed":true,
  "pointName":"…", "postName":"…", "attachments":[{ "attachmentId":"…", "kind":"IMAGE", "originalName":"…", "contentType":"image/jpeg", "size":1234 }] }

// ONE_WAY
{ "messageId":"…", "type":"BROADCAST", "roomId":"<Cajamarca P.S.>", "from":"Cajamarca P.S.", "text":"…", "replyAllowed":false, … }
```

`replyAllowed` es true solo si es DIRECT, la conversación está abierta y visible y el empleado está en turno.

**3. En la app (SGI Operador)** — `OperatorCommunicationResource`, `/api/v1/operator/communication`:

| ID | Endpoint | Uso |
|---|---|---|
| 0040 | `GET /conversations` | Cajamarca P.S. primero y conversaciones directas visibles |
| 0041 | `GET /sync?cursor=` | Cambios por `change_seq` (trigger de V152). Sin cursor: últimos 7 días. Se llama al conectar el socket, al abrir la app y con pull-to-refresh |
| 0042 | `GET /conversations/{id}/messages?before&limit` | Historial de una conversación o de la sala Cajamarca |
| 0043 | `POST /conversations/{id}/messages` (`Idempotency-Key = clientMessageId`) | Respuesta del empleado: 201 nueva, 200 reintento |
| 0044 | `POST /receipts` | DELIVERED/READ en lote (máx. 200) |
| 0045 | `POST /attachments` (multipart) | Adjuntos de la respuesta |
| 0046 | `GET /attachments/{id}/content` | Descarga sin revelar quién lo subió |

**Las respuestas del agente nunca viajan por el socket** (cm-socket no autentica): siempre van por la 0043. Reglas de la respuesta: conversación visible y abierta (`409 CLOSED`), empleado en turno (`409 FUERA_DE_TURNO`), no se responde en salas (`409 READ_ONLY`). La fila IN queda SENT y suma `owner_unread`.

**4. En la web** — bandeja W07, cabecera W08, timeline W09, escribir en el chat W10 (siempre TWO_WAY), detalle por destinatario W13 y **polling W14 `GET /changes?cursor` cada 15 s**. Al abrir el chat, W11 marca leídas las respuestas y publica `com.leido` (`{conversationId, upTo, readAt}`) al agente. W15 cierra la conversación y publica `com.conversacion` (`{conversationId, status:"CLOSED"}`); el agente no puede responder hasta que el dueño vuelva a escribir.

**5. Estados y recibos** (`CommunicationReceipts`): mismas reglas que OBSINT (no retroceden, REJECTED solo por socket, fecha futura → ahora). READ de un TWO_WAY descuenta `agent_unread`. El agregado de `communication_message` es el menor avance de sus filas.

### 3.4 Flujo C — Chat de Punto desde SGI Cliente (CCC) — sin commit

Trabajo local en curso (archivos sin versionar: `clientapi/`, `PointThreads`, `ReceivedPointChats`, `frontend/src/communication/ReceivedPointChats.tsx`, `V195__client_api_access.sql`).

```text
SGI Cliente (usuario del CCC)
  GET  /api/v1/client/points/{pointId}/chat/{employeeId}/messages   (SGI_CCC_SGI_COM_0010_v001)
  POST /api/v1/client/points/{pointId}/chat/{employeeId}/messages   (SGI_CCC_SGI_COM_0011_v001)
        │ ClientApiGuard (token M2M de IDENT, X-User-*, alcance, límite 120/min)
        ▼
  PointChatActions: el empleado debe ser responsable del Punto (coordinador, supervisor o monitor)
        │ PointThreads.send → CommunicationService (conversación dueño = correo del usuario CCC)
        ├─ Supervisor  → fila PENDING → socket com.mensaje + push → app SGI Operador (flujo B)
        └─ Coordinador / Monitor → fila SENT directa, sin socket (no usan la app)
                 │
                 ▼
   Web de Comando: bandeja "Chats recibidos" (ReceivedPointChats, roles COORDINADOR_COMPANIA y MONITOR)
     GET  /api/communication/received                 conversaciones donde su persona es el empleado
     GET  /api/communication/received/{id}/messages   historial (polling 15 s)
     POST /api/communication/received/{id}/messages   respuesta (sin exigir turno)
```

Mensajes de texto (500 caracteres), sin adjuntos. El CCC no guarda nada: Comando es el sistema de registro.

---

## 4. Configuración

| Variable | Predeterminado |
|---|---|
| `SGI_SOCKET_ENABLED` | `false` |
| `SGI_SOCKET_URL` | `https://apps.cajamarca.ec/dev.socket` |
| `SGI_SOCKET_SOURCE` | `sgi-comando` |
| `SGI_SOCKET_EVENT` | `obsint.mensaje` |
| `SGI_SOCKET_CHANNEL_PREFIX` | `persona.` |
| `SGI_SOCKET_HTTP_TIMEOUT_SECONDS` | `5` |
| `SGI_SOCKET_DISPATCH_EVERY` / `_BATCH_SIZE` | `5s` / `50` |
| `SGI_SOCKET_MESSAGE_TTL_MINUTES` | `30` (OBSINT) |
| `SGI_SOCKET_OPERATOR_SYNC_HOURS` | `24` (0033) |
| `SGI_SOCKET_PRESENCE_ENABLED` | `true` |
| `SGI_SOCKET_ACK_ALLOWED_IPS` / `SGI_SOCKET_ACK_TOKEN` | vacíos |
| `SGI_PUSH_ENABLED` | `false` |
| `SGI_PUSH_CREDENTIALS_PATH` / `_JSON` / `_PROJECT_ID` | vacíos |
| `SGI_PUSH_FCM_URL` / `_HTTP_TIMEOUT_SECONDS` | `https://fcm.googleapis.com` / `5` |
| `SGI_COMMUNICATION_ENABLED` | `false` |
| `SGI_COMMUNICATION_BROADCAST_ROOM_NAME` | `Cajamarca P.S.` |
| `SGI_COMMUNICATION_ONE_WAY_ROLES` | `PRESIDENTE,GERENCIA_GENERAL` |
| `SGI_COMMUNICATION_DISPATCH_EVERY` / `_BATCH_SIZE` | `5s` / `50` |
| `SGI_COMMUNICATION_MAX_RECIPIENTS` | `500` |
| `SGI_COMMUNICATION_SOCKET_RETRY_TTL_HOURS` | `24` |
| `SGI_COMMUNICATION_PUSH_TTL_HOURS` | `24` |
| `SGI_COMMUNICATION_OPERATOR_INITIAL_SYNC_DAYS` | `7` |
| `SGI_COMMUNICATION_ATTACHMENTS_MAX_FILES` / `_MAX_IMAGE_MB` / `_MAX_FILE_MB` | `5` / `5` / `20` |

Para enviar de verdad hacen falta `SGI_SOCKET_ENABLED=true` (OBSINT deja de quedar en TEST) y, para el chat, también `SGI_COMMUNICATION_ENABLED=true`. El push requiere además `SGI_PUSH_ENABLED=true` y credenciales. Las credenciales reales van fuera de los archivos versionados.

Diagnóstico:

```powershell
Invoke-RestMethod http://localhost:8080/q/health/group/socket
```

---

## 5. Componentes

Bajo `backend/src/main/java/com/cajamarca/sgi/comando/`:

- `socket/`: `SocketConfig`, `SocketPublisher`, `SocketPresence`, `SocketHealthCheck`, `SocketAckResource`.
- `push/`: `PushConfig`, `PushCredentials`, `PushPublisher`.
- `obsint/`: `ObsintAgentMessage`, `ObsintAgentMessageRecipient`, `ObsintAgentRecipients`, `ObsintMessageDispatcher`, `ObsintMessageQueued`, `ObsintMessageReceipts`, `ObsintService`, `ObsintResource`.
- `operator/OperatorMessageResource` (0033, 0034, 0037).
- `communication/`: `CommunicationService`, `CommunicationDispatcher`, `CommunicationReceipts`, `CommunicationPayloads`, `CommunicationRecipients`, `CommunicationShifts`, `CommunicationRooms`, `CommunicationAttachments`, `CommunicationResource` (W01–W16), `OperatorCommunicationResource` (0040–0046), `PointThreads`, `ReceivedPointChats`.
- `clientapi/ClientPointChatResource`, `PointChatActions` (0010, 0011 del CCC).

Migraciones: V119/V120 (destinatarios OBSINT y persona), V123 (cargo del remitente), V125 (salas), V127 (push OBSINT), V152 (chat de Comunicación, `change_seq`), V162 (nombre de la sala Cajamarca P.S.), V195 (acceso Client API).

Frontend: `frontend/src/obsint/ObsintCommPanel.tsx` (Consola), pantalla Comunicación y `frontend/src/communication/ReceivedPointChats.tsx`.

---

## 6. Pendientes y verificación

- **cm-socket**: configurar `CM_SOCKET_SERVICE_SGI_COMANDO_ACK_URL` hacia `/api/internal/socket/acks`, permitir `source=sgi-comando` y, si se usa token, enviar `X-Socket-Ack-Token`. El gateway no reintenta el callback; la REST de Operador cubre esa pérdida.
- **Servidor**: definir `SGI_SOCKET_ACK_ALLOWED_IPS`; salida HTTPS a `fcm.googleapis.com` y `oauth2.googleapis.com` para el push.
- **App SGI Operador** (otro repositorio): atender `obsint.mensaje`, `com.mensaje`, `com.leido` y `com.conversacion`; deduplicar por id; ACK con `ref=<id de la fila>`; confirmar también por REST; sincronizar al conectar, abrir y volver de segundo plano; habilitar Comunicación para el Supervisor.
- **Seguridad conocida**: cm-socket y los topics FCM no autentican; quien conozca un `persona_id` puede escuchar. Por eso las respuestas solo van por REST autenticada y el unidireccional no lleva remitente. Mejora futura: ticket firmado por Comando para suscribirse.
- **Web en tiempo real**: hoy polling. Fase 2: canal `comando.com.<ownerKey>` con eventos solo de ids.
- **Pruebas**: las automáticas usan un gateway HTTP simulado bajo `src/test`; no publican al gateway real. Falta la prueba integrada extremo a extremo (Comando → cm-socket → app real → ACK → Comando) y la del chat de Punto del CCC, que aún no tiene commit.
