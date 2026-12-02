# Plan: Comunicación con agentes (SGI: Comando → SGI: Operador)

| | |
|---|---|
| Estado | Plan (DESIGN). No hay código todavía. |
| Fecha | 2026-11-16 |
| Proyectos | `sgi-comando_dev` (backend + web), `sgi-operador_dev` (app Android), `cm-socket` (sin cambios de código en el MVP) |
| Base existente | Mensajería OBSINT: `communication_room` (V125), `ObsintMessageDispatcher`, `SocketPublisher`, `PushPublisher`, `SocketAckResource`, `OperatorMessageResource` (0033, 0034, 0037). Ver `docs/IMPLEMENTACION_SOCKET_OBSINT.md`. |

---

## 1. Objetivo

Pantalla **Operaciones › Comunicación** de SGI: Comando. Un usuario con acceso a ella envía mensajes a los agentes de seguridad de sus compañías. En SGI: Operador, el módulo Comunicación lo usan el **Agente** y el **Supervisor de Seguridad**. Los mensajes llegan a SGI: Operador en tiempo real (socket), con notificación push y por sincronización REST.

Hay dos modos de envío:

| Modo | Código | Qué ve el usuario de Comando | Qué ve el agente en SGI: Operador |
|---|---|---|---|
| **Bidireccional** (respuesta posible) | `TWO_WAY` | Una conversación 1 a 1 con el agente. Cabecera: nombre del agente, punto y puesto. El mensaje lleva la etiqueta "Bidireccional". | La misma conversación. Cabecera: **"Nombre • Cargo"** del usuario de Comando. Puede responder **solo mientras está en turno**. |
| **Unidireccional** (anónimo) | `ONE_WAY` | El mensaje queda registrado **en su conversación 1 a 1 con ese agente**, con la etiqueta "Anónimo". Si la conversación no existía, se crea solo del lado de Comando. | Le llega a la sala **"Cajamarca"**, con remitente "Cajamarca". No puede responder. **Nunca** lo ve en la conversación 1 a 1. |

## 2. Decisiones confirmadas

| # | Tema | Decisión |
|---|---|---|
| 1 | Visibilidad en Comando | Cada usuario ve **solo sus conversaciones**. Los KPIs se calculan sobre sus conversaciones. |
| 2 | Destinatarios | **Todos los empleados activos de la compañía** que sean Agente o Supervisor de Seguridad. Al listarlos, cada uno trae una etiqueta de turno: `EN_TURNO` o `FUERA_DE_TURNO`. |
| 3 | Salas por defecto | Conviven **"Cajamarca"** y **"Monitor Consola"**. En la app, **Cajamarca va fijada primero**. |
| 4 | Respuestas del agente | Solo **mientras está en turno**. Comando sí puede escribirle fuera de turno. |
| 5 | Cabecera para el agente | **"Nombre • Cargo"** del usuario de Comando (p. ej. "Rubén Espinoza • Presidente"). |
| 6 | Conteo de KPIs | **Por destinatario.** Un envío a 6 agentes cuenta 6 mensajes, porque el % de leídos es por agente. |
| 7 | Adjuntos | **En el MVP.** Archivos e imágenes se guardan en **MinIO** con `StorageService`. |
| 8 | Supervisor en SGI: Operador | El **Supervisor de Seguridad** entra a Comunicación en la app **igual que el agente**: ve la sala Cajamarca y sus conversaciones, recibe socket y push, y responde mientras está en turno. No tiene acceso a la pantalla web de Comunicación. |

## 3. Reglas de negocio

1. **Anonimato del unidireccional.** Ni el payload del socket, ni el push, ni los endpoints de Operador, ni la descarga de adjuntos llevan datos del remitente de un `ONE_WAY`. Eso excluye nombre, cargo, usuario y también `conversationId`, porque permitiría relacionarlo con el chat 1 a 1. El remitente queda en Comando solo para auditoría y para su propio chat.
2. **Una conversación por (usuario de Comando, agente).** Se busca o se crea con `ON CONFLICT`. Se crea en el primer envío de cualquier modo. Solo se vuelve visible al agente con el primer `TWO_WAY` (`agent_visible = true`).
3. **Respuesta solo en turno.** El agente puede responder si se cumplen las tres condiciones:
   - La conversación es visible para él (`agent_visible`).
   - Está `OPEN`.
   - Tiene un turno vigente: `starts_at <= now < ends_at`, con la misma consulta de turno de `ObsintAgentRecipients`.

   Fuera de turno, la app muestra la caja deshabilitada con el motivo `FUERA_DE_TURNO`. El backend lo vuelve a validar al recibir la respuesta (409).
4. **Destinatario sin app.** Un empleado sin `persona_id` (sin vínculo IDENT) se lista con `reachable = false`. Si se le envía, su fila queda `FAILED / NO_PERSONA_LINK`, igual que en OBSINT.
5. **Texto:** hasta 500 caracteres. El mensaje debe tener texto, al menos un adjunto, o ambos.
6. **Sin vencimiento a FAILED por tiempo.** A diferencia de OBSINT (TTL de 30 min), un mensaje de chat no vence. Si el socket no lo entrega, sigue disponible por la sincronización REST (0041) hasta que la app lo confirma.
7. **El Supervisor es un destinatario más.** Todo lo que aplica al agente en la app (salas, conversaciones, respuesta solo en turno, anonimato de Cajamarca, adjuntos) aplica igual al Supervisor. La diferencia está en su turno: el Supervisor trabaja en un **puesto de coordinación** (`shift_occurrence.coordination_post_id`), no en un puesto de punto. Ver §8.6.
8. **Monitor Consola sigue siendo solo del agente.** Es la sala de la Consola OBSINT y la 0037 ya la oculta al Supervisor. El Supervisor ve Cajamarca y sus conversaciones directas.

---

## 4. Modelo de datos

Migración `V152__communication_chat.sql`. La V151 ya la ocupa `V151__estimated_checkpoint_distance.sql` en `sgiComandoDev`. Todas las tablas llevan `instance_country_id`, como el resto del sistema.

### 4.1 `communication_room` (existe; se amplía)

```sql
-- Permitir el nuevo origen (hoy el CHECK solo acepta OBSINT_CONSOLE)
ALTER TABLE communication_room DROP CONSTRAINT communication_room_source_check;
ALTER TABLE communication_room ADD CONSTRAINT communication_room_source_check
  CHECK (source IN ('OBSINT_CONSOLE','COMANDO_BROADCAST'));
-- Orden fijo en la app: Cajamarca primero. is_default sigue siendo Monitor Consola (OBSINT depende de eso).
ALTER TABLE communication_room ADD COLUMN sort_order int NOT NULL DEFAULT 100;
UPDATE communication_room SET sort_order = 10 WHERE code = 'MONITOR_CONSOLA';

INSERT INTO communication_room(id, instance_country_id, code, name, source, is_default, active, sort_order, created_at, updated_at)
SELECT gen_random_uuid(), c.instance_country_id, 'COMANDO_DIFUSION', 'Cajamarca', 'COMANDO_BROADCAST', false, true, 0, now(), now()
  FROM instance_country_context c WHERE c.singleton_key = 1
ON CONFLICT (instance_country_id, code) DO NOTHING;
```

- El nombre "Cajamarca" se puede cambiar por instancia (`sgi.communication.broadcast-room-name`). Si la sala falta, `CommunicationRooms.broadcast(tenant)` la crea, igual que `monitorConsole`.
- El nombre del CHECK puede ser otro en la base. Verificarlo con `\d communication_room` antes de escribir la migración.

### 4.2 `communication_message`: el envío (una fila por cada clic en "Enviar")

```sql
CREATE TABLE communication_message (
  id                  uuid PRIMARY KEY,
  instance_country_id uuid NOT NULL,
  company_id          uuid NOT NULL,
  mode                varchar(10) NOT NULL CHECK (mode IN ('ONE_WAY','TWO_WAY')),
  target              varchar(12) NOT NULL CHECK (target IN ('ALL','FILTER','AGENTS','CONVERSATION')),
  filter_client_id    uuid, filter_point_id uuid, filter_post_id uuid,
  text                varchar(500),
  sender_username     varchar(254) NOT NULL,   -- principal: correo con IDENT, usuario con UAT
  sender_persona_id   bigint,
  sender_name         varchar(200),            -- employee_operational_snapshot.full_name
  sender_role         varchar(120),            -- nombre del Rol del usuario en rbac/roles.json
  client_request_id   uuid NOT NULL,           -- = Idempotency-Key
  recipients_total    int NOT NULL DEFAULT 0,
  delivery_status     varchar(20) NOT NULL,    -- agregado: PENDING/SENT/DELIVERED/READ/FAILED
  sent_at             timestamptz NOT NULL,
  created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
  CONSTRAINT uq_communication_message_request UNIQUE (instance_country_id, sender_username, client_request_id)
);
CREATE INDEX ix_communication_message_sender ON communication_message(instance_country_id, sender_username, sent_at);
```

`target = CONVERSATION` corresponde a un mensaje escrito desde la caja del chat abierto (siempre `TWO_WAY`).

### 4.3 `communication_conversation`: conversación 1 a 1

```sql
CREATE TABLE communication_conversation (
  id                   uuid PRIMARY KEY,
  instance_country_id  uuid NOT NULL,
  company_id           uuid NOT NULL,
  owner_username       varchar(254) NOT NULL,
  owner_persona_id     bigint,
  owner_name           varchar(200),   -- se actualiza en cada envío
  owner_role           varchar(120),   -- "Nombre • Cargo" para el agente
  employee_id          uuid NOT NULL,
  agent_persona_id     bigint,
  agent_name           varchar(200),
  point_id uuid, point_name varchar(200), post_id uuid, post_name varchar(200),  -- referencia del último envío
  agent_visible        boolean NOT NULL DEFAULT false,
  status               varchar(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED')),
  last_message_at      timestamptz,
  last_message_preview varchar(160),
  last_message_kind    varchar(10),
  owner_unread         int NOT NULL DEFAULT 0,   -- respuestas sin leer en Comando
  agent_unread         int NOT NULL DEFAULT 0,   -- TWO_WAY sin leer por el agente
  created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
  CONSTRAINT uq_communication_conversation UNIQUE (instance_country_id, owner_username, employee_id)
);
CREATE INDEX ix_communication_conversation_owner ON communication_conversation(instance_country_id, owner_username, last_message_at DESC);
CREATE INDEX ix_communication_conversation_agent ON communication_conversation(instance_country_id, employee_id) WHERE agent_visible;
```

### 4.4 `communication_chat_message`: línea de tiempo y cola de entrega (una fila por agente)

```sql
CREATE SEQUENCE communication_change_seq;

CREATE TABLE communication_chat_message (
  id                  uuid PRIMARY KEY,          -- id que recibe la app y que vuelve en el ACK
  change_seq          bigint NOT NULL,           -- nextval(communication_change_seq) en cada insert/update
  instance_country_id uuid NOT NULL,
  conversation_id     uuid NOT NULL REFERENCES communication_conversation(id),
  message_id          uuid REFERENCES communication_message(id),   -- null en respuestas del agente
  room_id             uuid REFERENCES communication_room(id),      -- Cajamarca si es ONE_WAY
  direction           varchar(3)  NOT NULL CHECK (direction IN ('OUT','IN')),
  kind                varchar(10) NOT NULL CHECK (kind IN ('ONE_WAY','TWO_WAY','REPLY')),
  visible_to_agent    boolean NOT NULL,          -- false en ONE_WAY: el agente lo ve por room_id, no en el 1 a 1
  text                varchar(500),
  client_message_id   uuid,                      -- respuesta del agente (= Idempotency-Key)
  employee_id uuid NOT NULL, persona_id bigint, assignment_id uuid,
  company_id uuid NOT NULL, client_id uuid, point_id uuid, post_id uuid,
  point_name varchar(200), post_name varchar(200),
  shift_status        varchar(15),               -- EN_TURNO / FUERA_DE_TURNO al enviar (auditoría)
  status              varchar(20) NOT NULL,      -- PENDING, SENT, DELIVERED, READ, FAILED (IN: SENT y READ)
  attempts int NOT NULL DEFAULT 0, next_attempt_at timestamptz, last_error varchar(200), local_recipients int,
  sent_at timestamptz, delivered_at timestamptz, delivered_via varchar(20), read_at timestamptz, read_via varchar(20),
  push_sent_at timestamptz, push_error varchar(120),
  read_by_owner_at    timestamptz,               -- IN: leída en Comando ("Respuestas nuevas")
  created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
  CONSTRAINT uq_communication_reply UNIQUE (conversation_id, client_message_id)
);
CREATE INDEX ix_ccm_dispatch     ON communication_chat_message(next_attempt_at) WHERE status = 'PENDING' AND direction = 'OUT';
CREATE INDEX ix_ccm_conversation ON communication_chat_message(conversation_id, sent_at);
CREATE INDEX ix_ccm_agent_sync   ON communication_chat_message(instance_country_id, employee_id, change_seq);
CREATE INDEX ix_ccm_room         ON communication_chat_message(room_id, employee_id, sent_at) WHERE room_id IS NOT NULL;
CREATE INDEX ix_ccm_kpis         ON communication_chat_message(instance_country_id, company_id, sent_at);
```

`change_seq` es el cursor de sincronización de la app. Se toma en código, `select nextval('communication_change_seq')`, cada vez que la fila cambia: nueva, entregada, leída o leída por Comando. Con un cursor numérico no hay problemas de reloj ni de empates de `updated_at`.

### 4.5 `communication_attachment`: adjuntos en MinIO

```sql
CREATE TABLE communication_attachment (
  id                   uuid PRIMARY KEY,
  instance_country_id  uuid NOT NULL,
  client_attachment_id uuid NOT NULL,            -- id que genera el cliente (idempotencia)
  uploaded_by          varchar(254) NOT NULL,    -- principal web o sub de IDENT del agente
  uploader_side        varchar(10) NOT NULL CHECK (uploader_side IN ('COMANDO','OPERATOR')),
  message_id           uuid REFERENCES communication_message(id),       -- adjunto de un envío (compartido por N agentes)
  chat_message_id      uuid REFERENCES communication_chat_message(id),  -- adjunto de una respuesta o mensaje del chat
  kind                 varchar(10) NOT NULL CHECK (kind IN ('IMAGE','FILE')),
  original_name        varchar(200) NOT NULL,
  content_type         varchar(100) NOT NULL,
  size_bytes           bigint NOT NULL,
  sha256               char(64) NOT NULL,
  bucket               varchar(63) NOT NULL,
  object_key           varchar(300) NOT NULL,
  status               varchar(10) NOT NULL DEFAULT 'UPLOADED' CHECK (status IN ('UPLOADED','LINKED')),
  created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
  CONSTRAINT uq_communication_attachment_client UNIQUE (instance_country_id, uploaded_by, client_attachment_id)
);
CREATE INDEX ix_communication_attachment_message ON communication_attachment(message_id);
CREATE INDEX ix_communication_attachment_chat    ON communication_attachment(chat_message_id);
CREATE INDEX ix_communication_attachment_orphan  ON communication_attachment(created_at) WHERE status = 'UPLOADED';
```

### 4.6 Cómo encajan los dos modos

| Acción | `communication_message` | `communication_conversation` | `communication_chat_message` (por agente) |
|---|---|---|---|
| Enviar `TWO_WAY` a 6 agentes | 1 fila | 6 (buscar o crear); `agent_visible = true` | 6 filas `OUT/TWO_WAY`, `visible_to_agent = true`, `room_id = null` |
| Enviar `ONE_WAY` a 6 agentes | 1 fila | 6 (buscar o crear); `agent_visible` no cambia | 6 filas `OUT/ONE_WAY`, `visible_to_agent = false`, `room_id = Cajamarca` |
| El agente responde | — | `owner_unread + 1` | 1 fila `IN/REPLY`, `visible_to_agent = true`, `client_message_id` |

---

## 5. Autenticación y autorización (se conserva la actual)

### 5.1 Web de SGI: Comando

No se agrega ningún mecanismo nuevo. Los servicios de la pantalla usan lo mismo que el resto de la web.

| Aspecto | Cómo funciona hoy y se mantiene |
|---|---|
| Ruta | `/api/communication/**`, misma convención que `/api/obsint` y `/api/notifications`. **No** va bajo `/api/v1/operator`. Por eso `IdentAccessFilter` rechaza con 403 el token de la app (aud `SGI_OPR`), igual que en cualquier ruta que no sea del operador. |
| Credencial | `Authorization: Bearer <token IDENT>` (aud `SGI_COM`), validado por `IdentAuthenticationMechanism` → `IdentIdentityProvider`. Con `sgi.ident.enabled=false` (UAT) entra Basic con `app_user`, como hoy. || Cliente web | `request()` y `multipartRequest()` de `frontend/src/api.ts`. Ponen el header `Authorization`, renuevan el token en un 401 y reintentan una vez. `multipartRequest` ya envía `Idempotency-Key`. |
| Roles | `@RolesAllowed` en la clase con el grupo de coordinación: `PRESIDENTE`, `GERENCIA_GENERAL`, `DIRECTOR_OPERACIONES_LATAM`, `DIRECTOR_OPERACIONES_NACIONAL`, `DIRECTOR_NACIONAL`, `DIRECTOR_ZONAL`, `JEFE_REGIONAL`, `COORDINADOR_COMPANIA`, `ASISTENTE_COORDINACION`. Quedan fuera `SUPERVISOR_SEGURIDAD` y `AGENTE_SEGURIDAD`, que usan Comunicación desde la app (§5.2), y también `MONITOR` y `CLIENTE`. |
| Instancia | `TenantContext.instanceCountryId()`, que sale del token. Toda consulta filtra por `instance_country_id`. |
| Alcance territorial | `OperationalScopeService.allowedCompanyIds()` arma el combo de compañías. `requireCompany(companyId)` va en todo endpoint que reciba `companyId`. Al enviar se vuelve a validar que cada `employeeId` pertenezca a esa compañía. |
| Dueño | `owner_username = identity.getPrincipal().getName()`: el correo con IDENT, el usuario con UAT. Toda consulta de conversaciones, mensajes, adjuntos y KPIs filtra por ese dueño. Si la conversación es de otro usuario, responde **404**, no 403, para no revelar que existe. |
| Nombre • Cargo | `persona_id` con `IdentIdentity.personaId(identity)`. En UAT se resuelve con `operator_employee_binding`, igual que `MonitorShiftScope.persona()`. Con él se toma `full_name` de `employee_operational_snapshot` (si no, por `corporate_email`; si no, `app_user.display_name` o el principal). El cargo es el nombre del Rol del usuario en `rbac/roles.json` (el catálogo que SGI publica en IDENT), no el `role_code` de DHO. |
| Idempotencia | `@HeaderParam("Idempotency-Key")` debe coincidir con `clientRequestId` del body, mismo patrón que `OperatorReportResource`. Si se repite, devuelve el resultado ya guardado. |
| Feature flag | `GET /api/communication/access` → `{enabled}`, como `obsintApi.access()`. Lo apaga `sgi.communication.enabled`. |

### 5.2 App SGI: Operador

Se sigue la autenticación de los servicios de operador que ya existen (`OperatorMessageResource`, `OperatorEvidenceResource`, `OperatorReportResource`).

| Aspecto | Cómo funciona hoy y se mantiene |
|---|---|
| Ruta | `/api/v1/operator/communication/**`. `OperatorRoutes.isOperatorApi` ya permite estas rutas para el token `SGI_OPR`; no hay que tocar `OperatorRoutes`. |
| Credencial principal | `Authorization: Bearer <token IDENT aud=SGI_OPR>`. El principal es el `sub` de IDENT. Los roles `AGENTE`/`SUPERVISOR` se traducen a `AGENTE_SEGURIDAD`/`SUPERVISOR_SEGURIDAD` (`IdentIdentityProvider`). |
| Credencial alterna | `X-Persona-Id` o el parámetro `personaId` sin token (`PersonaAuthenticationMechanism`, prioridad 100). Aplica a estas rutas porque son rutas del operador, igual que a la 0033. Ver el riesgo en §13. |
| Anotación | `@Authenticated` en la clase, igual que `OperatorMessageResource`. |
| Agente y Supervisor | Los dos usan los mismos endpoints. `OperatorContext.employee()` ya acepta `AGENTE_SEGURIDAD` y `SUPERVISOR_SEGURIDAD`. Los endpoints nuevos **no** filtran con `context.isAgent()`, a diferencia de la 0037. |
| Empleado | `OperatorContext.employee()` en cada método. Exige IDENT y un rol de operador, y resuelve el `employee_id` por `persona_id`. Toda consulta filtra por ese empleado: nunca se devuelve una fila de otro agente. |
| Cabeceras de la app | `ReliefClient` ya envía `X-Persona-Id`, `X-Interconnection-Id` y `X-Interface-Id`. La URL se resuelve en CORE con el ID de interconexión; no hay hosts fijos. |
| Interconexiones | Cada endpoint nuevo se registra en CORE con su ID `SGI_OPR_SGI_COM_00NN_v001`, en el catálogo de la app (`SgiOprInterconnectionCatalog`) y en `docs/API_CATALOG.md` / `INTERCONNECTIONS.md`. En la app, la última es la 0039; las nuevas van de la **0040 a la 0046**. |
| Idempotencia | En las escrituras, `Idempotency-Key` = id estable que genera la app: `clientMessageId` para la respuesta y `uploadBatchId` para los adjuntos. Debe coincidir con el body, como en `OperatorReportResource` y en la bitácora de `OperatorResource`. |
| Turno | Se valida con la consulta de turno vigente de `operational_assignment` + `shift_occurrence`, con el mismo criterio que `ObsintAgentRecipients.onShift`. |
| ACK del socket | `POST /api/internal/socket/acks` (`SocketAckResource`, `@PermitAll`). Se protege con `sgi.socket.ack.allowed-ips` y `sgi.socket.ack.token` (`X-Socket-Ack-Token`), como hoy. Solo se amplía el enrutamiento (ver §8.3). |

---

## 6. Servicios para la web de SGI: Comando (`/api/communication`)

Clase `CommunicationResource` (paquete `communication`), `@Produces/@Consumes JSON`, `@RolesAllowed` del grupo de §5.1. Las fechas van en ISO-8601 UTC.

| ID | Método y ruta | Para qué |
|---|---|---|
| W01 | `GET /access` | Habilitación y límites |
| W02 | `GET /filters?companyId=` | Combos Compañía → Cliente → Punto → Puesto |
| W03 | `GET /summary?companyId&clientId&pointId&postId&from&to` | KPIs |
| W04 | `GET /recipients?companyId&clientId&pointId&postId&q&shift=` | Tabla de agentes con etiqueta de turno |
| W05 | `POST /attachments` (multipart) | Subir adjuntos a MinIO antes de enviar |
| W06 | `POST /messages` | Enviar desde "Redactar mensaje" |
| W07 | `GET /conversations?companyId&clientId&pointId&postId&from&to&q&cursor&limit` | Lista de la izquierda |
| W08 | `GET /conversations/{id}` | Cabecera del chat |
| W09 | `GET /conversations/{id}/messages?before&limit` | Historial del chat |
| W10 | `POST /conversations/{id}/messages` | Caja "Escribe un mensaje…" del chat abierto |
| W11 | `POST /conversations/{id}/read` | Marcar respuestas como leídas |
| W12 | `GET /attachments/{id}/content` | Ver o descargar un adjunto |
| W13 | `GET /messages/{messageId}` | Detalle de un envío con el estado por destinatario (auditoría) |
| W14 | `GET /changes?cursor=` | Polling liviano: qué cambió desde el último cursor |
| W15 | `POST /conversations/{id}/close` | Cerrar la conversación (menú ⋮) |

### W01 `GET /access`

```json
{ "enabled": true, "canSend": true, "maxTextLength": 500, "broadcastRoomName": "Cajamarca",
  "attachments": { "maxFiles": 5, "maxImageBytes": 5242880, "maxFileBytes": 20971520,
                   "imageTypes": ["image/jpeg","image/png","image/webp"],
                   "fileTypes": ["application/pdf","application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                 "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"] } }
```

### W02 `GET /filters?companyId=`

Sin `companyId` devuelve solo las compañías del alcance. Con `companyId` (validado con `requireCompany`) devuelve sus clientes, puntos y puestos. La relación es `point.company_id`, `point.service_id → service.client_id` y `post.point_id`.

```json
{ "companies": [{"id":"…","name":"Acero Caribe S.A."}],
  "clients":   [{"id":"…","name":"…","parentId":"<companyId>"}],
  "points":    [{"id":"…","name":"Acceso Principal","parentId":"<clientId>"}],
  "posts":     [{"id":"…","name":"Guardia","parentId":"<pointId>"}] }
```

### W03 `GET /summary`

Solo cuenta filas de conversaciones del usuario (`owner_username`). `companyId` es obligatorio; el resto de filtros es opcional. Los filtros de cliente, punto y puesto se aplican sobre la referencia guardada en la fila (`client_id`, `point_id`, `post_id`).

| KPI | Cálculo (por destinatario) |
|---|---|
| `total` | Filas `OUT` + `IN` en el rango |
| `sent` | Filas `OUT` (`ONE_WAY` + `TWO_WAY`) en el rango |
| `read` / `readPct` | Filas `OUT` con `read_at`; `read / sent` |
| `newReplies` | Filas `IN` con `read_by_owner_at IS NULL`, **sin importar el rango**, porque es trabajo pendiente |
| `totalDeltaPct` | `total` contra el periodo anterior de la misma duración |

```json
{ "total": 128, "sent": 74, "read": 58, "readPct": 78.4, "newReplies": 5, "previousTotal": 114, "totalDeltaPct": 12.3 }
```

### W04 `GET /recipients`

Empleados con `employee_operational_snapshot.employment_status = 'ACTIVE'`, `company_id` de la compañía, y cargo de Agente o Supervisor de Seguridad (`AssignmentRolePolicy.matchesRequiredRole`, el mismo criterio de `PersonaIdentityProvider`).

**Punto y puesto de referencia**, en este orden:
1. El turno vigente: `EN_TURNO`.
2. Si no hay, el próximo turno en las siguientes 24 h.
3. Si no hay, el último turno de los últimos 30 días.
4. Si no hay ninguno, `null`.

Los filtros de cliente, punto y puesto usan esa referencia.

**Supervisores en la lista.** Su turno es de un puesto de coordinación, no de un puesto de punto. Por eso:
- `pointName` y `postName` quedan vacíos y se llena `coordinationPostName`, el puesto de supervisión de ese turno.
- Sin filtro de punto ni de puesto, aparecen siempre.
- Con filtro de punto o de cliente, aparecen si su Ruta de Supervisión de referencia incluye ese punto (`supervision_route_point`, misma regla de ruta que `PostConfigurationResource.requirePointInAssignedRoute`).
- Con filtro de puesto, no aparecen. `shift=ON|OFF|ALL` filtra por la etiqueta (por defecto `ALL`). `online` sale de `SocketPresence.online(personaId)`, que ya cachea 15 s.

```json
[{ "employeeId":"…", "fullName":"Bailon Leon Jhonny Ramon", "role":"Agente de Seguridad",
   "photoUrl":"/api/…/photo",
   "clientId":"…", "pointId":"…", "pointName":"Acceso Principal", "postId":"…", "postName":"Guardia",
   "coordinationPostName": null,
   "shiftStatus":"EN_TURNO", "shiftLabel":"En turno",
   "shiftStartsAt":"2026-11-16T12:00:00Z", "shiftEndsAt":"2026-11-17T00:00:00Z",
   "reachable": true, "online": true }]
```

`shiftLabel` es `"En turno"` o `"Fuera de turno"`. Para la foto se reutiliza el endpoint de foto de empleado que ya usa Asignaciones (`EmployeePhotoResource`).

### W05 `POST /attachments` (multipart/form-data)

Sigue el contrato de evidencias (`EvidenceUploadContract`): una parte `metadata` con el JSON como texto y partes `files` nombradas `<clientAttachmentId>.<ext>`. El `Idempotency-Key` debe ser igual a `uploadBatchId`.

```json
// metadata
{ "uploadBatchId":"…", "companyId":"…",
  "items":[{ "clientAttachmentId":"…", "kind":"IMAGE", "originalName":"foto.jpg", "sha256":"<64 hex>" }] }
// respuesta
[{ "attachmentId":"…", "clientAttachmentId":"…", "kind":"IMAGE", "contentType":"image/jpeg", "size":182340, "originalName":"foto.jpg" }]
```

Validaciones:
- El tipo real se detecta con `ImageSniffer` en las imágenes y por firma en PDF y Office. No se confía en el `Content-Type` que manda el cliente.
- El `sha256` se recalcula con `Digests`.
- Se aplican los límites de W01.
- Queda en `UPLOADED` hasta que un envío lo vincula. Ver §8.7.

### W06 `POST /messages`

El header `Idempotency-Key` debe ser igual a `clientRequestId`.

```json
{ "clientRequestId":"…", "companyId":"…",
  "target":"AGENTS",                       // ALL | FILTER | AGENTS
  "filter":{ "clientId":null, "pointId":null, "postId":null },
  "employeeIds":["…","…"],                 // solo con AGENTS
  "mode":"TWO_WAY",                        // ONE_WAY | TWO_WAY
  "text":"Mantener el monitoreo en el punto…",
  "attachmentIds":["…"] }
```

```json
{ "messageId":"…", "mode":"TWO_WAY", "recipientsTotal":6,
  "unreachable":[{ "employeeId":"…", "fullName":"…", "reason":"NO_PERSONA_LINK" }],
  "conversations":[{ "conversationId":"…", "employeeId":"…" }] }
```

Reglas:
- `ALL` = W04 sin filtros.
- `FILTER` = W04 con el filtro.
- `AGENTS` = cada id debe estar en W04 de esa compañía; si no, 400.
- Máximo `sgi.communication.max-recipients` destinatarios (por defecto 500).
- Los adjuntos deben ser del mismo usuario y estar en `UPLOADED`. Pasan a `LINKED` con `message_id`.

### W07 `GET /conversations`

```json
{ "items":[{ "conversationId":"…", "employeeId":"…", "agentName":"Bailon Leon Jhonny Ramon", "agentRole":"Agente de Seguridad",
             "photoUrl":"…", "pointName":"Acceso Principal", "postName":"Guardia",
             "lastMessageAt":"…", "lastMessagePreview":"Confirmo, ronda iniciada…",
             "lastMessageDirection":"IN", "lastMessageKind":"REPLY", "lastMessageStatus":"READ",
             "unreadReplies":1, "agentVisible":true, "status":"OPEN" }],
  "nextCursor":"…" }
```

Se ordena por `last_message_at desc`. `q` busca en el nombre del agente. El cursor es `(last_message_at, id)`.

### W08 `GET /conversations/{id}`

Datos de la cabecera: nombre, foto, punto, puesto, `shiftStatus`/`shiftLabel` actuales, `online` y `status`.

### W09 `GET /conversations/{id}/messages?before=<id>&limit=50`

```json
{ "items":[
   { "id":"…", "direction":"OUT", "kind":"ONE_WAY", "tag":"ANONIMO", "text":"Recordar el cumplimiento…",
     "sentAt":"…", "status":"READ", "deliveredAt":"…", "readAt":"…", "authorName":"Rubén Espinoza", "attachments":[] },
   { "id":"…", "direction":"OUT", "kind":"TWO_WAY", "tag":"BIDIRECCIONAL", "text":"Mantener el monitoreo…", "status":"READ", "…":"…" },
   { "id":"…", "direction":"IN",  "kind":"REPLY", "tag":null, "text":"Recibido, en ejecución.", "sentAt":"…",
     "authorName":"Bailon Leon Jhonny Ramon",
     "attachments":[{ "attachmentId":"…", "kind":"IMAGE", "originalName":"…", "contentType":"image/jpeg", "size":1234 }] } ],
  "hasMore": false }
```

### W10 `POST /conversations/{id}/messages`

El header `Idempotency-Key` debe ser igual a `clientRequestId`. Body: `{ "clientRequestId":"…", "text":"…", "attachmentIds":[] }`.

Crea un `communication_message` con `target=CONVERSATION` y `mode=TWO_WAY`, y una fila `OUT/TWO_WAY`. Si la conversación está `CLOSED`, la reabre.

### W11 `POST /conversations/{id}/read`

Body: `{ "upTo":"<chatMessageId>" }`. Marca `read_by_owner_at` en las filas `IN` hasta ese id y pone `owner_unread = 0`. Si el agente está en línea, publica `com.leido` en su canal.

### W12 `GET /attachments/{id}/content`

Devuelve el binario leído de MinIO (`StorageService.read`) con `Cache-Control: no-store`. Solo si el adjunto pertenece a una conversación del usuario: por el envío (`message_id`) o por una fila de su conversación (`chat_message_id`). `?download=true` agrega `Content-Disposition: attachment`.

### W13 `GET /messages/{messageId}`

Detalle de un envío del usuario: `counts{total,sent,delivered,read,failed}` y `recipients[]`, con el mismo formato que `ObsintMessage` del frontend. Sirve para auditoría.

### W14 `GET /changes?cursor=`

Polling liviano mientras no exista el canal web del socket (§9.2):

```json
{ "cursor":"…", "conversationIds":["…"], "newReplies":5 }
```

La web refresca la lista y el chat abierto solo cuando algo cambió.

### Campana de notificaciones

`GET /api/notifications` (`NotificationResource`) agrega items `type=COMUNICACION_RESPUESTA` con `destination='Comunicación'`: una por conversación con respuestas sin leer del usuario. El título es "Respuesta de <agente>" y lleva `pointName` y `postName`.

---

## 7. Servicios para SGI: Operador (`/api/v1/operator/communication`)

Clase `OperatorCommunicationResource`, `@Authenticated`, con `context.employee()` en cada método (§5.2). Las interconexiones nuevas se registran en CORE:

| ID | Método y ruta | Para qué |
|---|---|---|
| `SGI_OPR_SGI_COM_0040_v001` | `GET /conversations` | Salas y conversaciones del agente |
| `SGI_OPR_SGI_COM_0041_v001` | `GET /sync?cursor=` | Cambios desde el cursor |
| `SGI_OPR_SGI_COM_0042_v001` | `GET /conversations/{id}/messages?before&limit` | Historial paginado |
| `SGI_OPR_SGI_COM_0043_v001` | `POST /conversations/{id}/messages` | Respuesta del agente |
| `SGI_OPR_SGI_COM_0044_v001` | `POST /receipts` | Recibos DELIVERED y READ en lote |
| `SGI_OPR_SGI_COM_0045_v001` | `POST /attachments` (multipart) | Subir adjuntos de una respuesta |
| `SGI_OPR_SGI_COM_0046_v001` | `GET /attachments/{id}/content` | Descargar un adjunto |

Las 0033, 0034 y 0037 de OBSINT siguen igual. Hay un solo ajuste en la 0037: excluir `source = 'COMANDO_BROADCAST'`. Así una app vieja no muestra "Cajamarca" vacía y el Supervisor no la recibe por esa vía.

### 0040 `GET /conversations`

Devuelve, en este orden:
1. La sala **Cajamarca**, siempre fija primero (`sort_order = 0`).
2. Las conversaciones `DIRECT` con `agent_visible = true`, ordenadas por último mensaje.

"Monitor Consola" sigue llegando por la 0037. La app la ubica después de Cajamarca. Al Supervisor la 0037 no le devuelve Monitor Consola, así que su lista es Cajamarca y sus conversaciones.

Para el Supervisor, el `subtitle` de una conversación lleva su puesto de coordinación en lugar de punto y puesto.

```json
[ { "id":"<roomId>", "type":"BROADCAST", "title":"Cajamarca", "pinned":true, "sortOrder":0,
    "readOnly":true, "canReply":false, "replyBlockedReason":"READ_ONLY",
    "lastMessageAt":"…", "lastMessageFrom":"Cajamarca", "lastMessageText":"…", "unreadCount":2 },
  { "id":"<conversationId>", "type":"DIRECT", "title":"Rubén Espinoza • Presidente", "pinned":false,
    "readOnly":false, "canReply":false, "replyBlockedReason":"FUERA_DE_TURNO",
    "lastMessageAt":"…", "lastMessageFrom":"Rubén Espinoza • Presidente", "lastMessageText":"…", "unreadCount":1 } ]
```

`replyBlockedReason` puede ser `null`, `READ_ONLY`, `FUERA_DE_TURNO` o `CLOSED`. `canReply` se calcula en cada llamada con el turno vigente del agente.

### 0041 `GET /sync?cursor=`

Sin cursor, devuelve los últimos `sgi.communication.operator-initial-sync-days` días (7 por defecto). Con cursor, las filas del agente con `change_seq > cursor` y `visible_to_agent OR room_id IS NOT NULL`.

```json
{ "cursor":"18342", "serverTime":"…",
  "messages":[
    { "messageId":"…", "type":"DIRECT", "conversationId":"…", "direction":"OUT",
      "from":"Rubén Espinoza • Presidente", "text":"…", "sentAt":"…", "status":"DELIVERED", "attachments":[…] },
    { "messageId":"…", "type":"BROADCAST", "roomId":"…", "direction":"OUT",
      "from":"Cajamarca", "text":"…", "sentAt":"…", "status":"SENT", "attachments":[…] },
    { "messageId":"…", "type":"DIRECT", "conversationId":"…", "direction":"IN", "clientMessageId":"…",
      "text":"Recibido, en ejecución.", "sentAt":"…", "status":"READ", "readAt":"…" } ],
  "conversations":[ /* cabeceras que cambiaron: mismo formato que 0040 */ ] }
```

Un mensaje `BROADCAST` **nunca** trae `conversationId` ni datos del remitente.

### 0042 `GET /conversations/{id}/messages?before=<messageId>&limit=50`

`{id}` puede ser una conversación `DIRECT` del agente o el `roomId` de Cajamarca. En Cajamarca solo devuelve las filas `ONE_WAY` del agente. El formato es el mismo de la 0041 y la respuesta trae `hasMore`.

### 0043 `POST /conversations/{id}/messages`

El header `Idempotency-Key` debe ser igual a `clientMessageId`.

```json
{ "clientMessageId":"…", "text":"Recibido, en ejecución.", "attachmentIds":[], "createdAt":"2026-11-16T15:20:00.000Z" }
```

| Respuesta | Cuándo |
|---|---|
| `201` con la fila (`messageId`, `status:"SENT"`, `sentAt`) | Se guardó. Un reintento con el mismo `clientMessageId` devuelve la misma fila con `200`. |
| `404` | La conversación no es del agente o no le es visible |
| `409 {"code":"READ_ONLY"}` | Se intentó responder en la sala Cajamarca |
| `409 {"code":"FUERA_DE_TURNO"}` | El agente no tiene un turno vigente |
| `409 {"code":"CLOSED"}` | La conversación está cerrada |
| `400` | Sin texto ni adjuntos, más de 500 caracteres, o un adjunto que no es del agente |

Al guardar se actualiza la conversación (`owner_unread + 1`, último mensaje) y se avisa a Comando (§9.2 y la campana).

### 0044 `POST /receipts`

```json
{ "items":[{ "messageId":"…", "status":"READ" }] }   // DELIVERED | READ
```

Aplica `CommunicationReceipts` con `via = OPERATOR_API` (el estado nunca retrocede) y devuelve `{ "applied": n }`. Los ids que no son del agente se ignoran sin error, para no revelar si existen. Es idempotente.

### 0045 `POST /attachments` (multipart)

Mismo contrato que W05: `metadata` con `uploadBatchId` e `items[]`, partes `files` nombradas `<clientAttachmentId>.<ext>`, e `Idempotency-Key = uploadBatchId`. Para las fotos de cámara se aceptan `source: CAMERA | GALLERY`, igual que en las evidencias. El adjunto queda `UPLOADED` con `uploaded_by = sub` del agente y se vincula al enviar la 0043.

### 0046 `GET /attachments/{id}/content`

Solo si el adjunto está en una fila visible para ese agente: su conversación `DIRECT`, su fila `ONE_WAY` de Cajamarca o su propia respuesta. Devuelve el binario de MinIO con `Cache-Control: no-store`. La respuesta no lleva ningún dato de quién subió el adjunto.

---

## 8. Procesos backend

Componentes del paquete `communication`:

| Clase | Qué hace |
|---|---|
| `CommunicationService` | Envíos y conversaciones |
| `CommunicationRecipients` | Destinatarios activos, etiqueta de turno y referencia de punto/puesto |
| `CommunicationDispatcher` | Cola de entrega al socket y al push |
| `CommunicationReceipts` | Recibos DELIVERED y READ |
| `CommunicationAttachments` | Adjuntos en MinIO |
| `CommunicationRooms` | Existe. Se agrega `broadcast(tenant)`. |

### 8.1 Envío desde Comando (W06 / W10)

Todo ocurre en una sola transacción:
1. Validar compañía, destinatarios, modo, texto y adjuntos. Si el `client_request_id` ya existe, devolver el resultado guardado.
2. Resolver los destinatarios con `CommunicationRecipients`. Se guarda una foto de cada uno: punto, puesto, cliente y etiqueta de turno.
3. Insertar `communication_message`.
4. Por cada destinatario:
   - Buscar o crear la conversación (`insert … on conflict do nothing` + `select`).
   - Actualizar `owner_name`, `owner_role`, la referencia de punto/puesto y el último mensaje.
   - Insertar la fila `communication_chat_message`:
     - `TWO_WAY`: `visible_to_agent = true`, `room_id = null`; en la conversación, `agent_visible = true` y `agent_unread + 1`.
     - `ONE_WAY`: `visible_to_agent = false`, `room_id = Cajamarca`.
     - Sin `persona_id`: `status = FAILED`, `last_error = NO_PERSONA_LINK`. Si no, `PENDING` con `next_attempt_at = now`.
5. Vincular los adjuntos (`LINKED`, `message_id`).
6. Calcular el agregado `delivery_status` y disparar `CommunicationMessageQueued(messageId)`, que se observa con `AFTER_SUCCESS`.

### 8.2 Despacho (`CommunicationDispatcher`)

Es una clase nueva. **No modifica `ObsintMessageDispatcher`**, que pertenece a una línea congelada. Usa el mismo patrón:
- Se ejecuta con `@Scheduled(every = "${sgi.communication.dispatch-every:5s}", concurrentExecution = SKIP)` y también al recibir el evento después del commit.
- Toma una fila por transacción: `select … where status='PENDING' and direction='OUT' and next_attempt_at <= now() order by next_attempt_at limit 1 for update skip locked`.
- Publica con `SocketPublisher.publish(id, "persona.<personaId>", "com.mensaje", payload)`. Es una sobrecarga nueva con `event`; el método actual delega con `config.event()`, así que es un cambio aditivo.
- Según la respuesta del gateway:

| Resultado | Qué pasa |
|---|---|
| `ACCEPTED` | `status = SENT`, `sent_at`, `local_recipients`. Luego push (§10): `push_sent_at` o `push_error`. |
| `REJECTED` | `FAILED`, con el motivo en `last_error` |
| `UNAVAILABLE` | `attempts + 1`, `next_attempt_at = now + backoff` (5 s hasta 300 s, igual que OBSINT) |

- Si una fila pasa `sgi.communication.socket-retry-ttl-hours` (24 h) sin que el gateway la acepte, se deja de reintentar: `next_attempt_at = null`, `last_error = SOCKET_RETRY_EXPIRED`. **El estado sigue `PENDING`**, porque la app la recibe por la 0041 y la marca `DELIVERED`.
- Cada cambio de estado toma un nuevo `change_seq` y recalcula el agregado del envío (bloqueando primero la fila y después el envío, igual que OBSINT).

### 8.3 Recibos (ACK del socket y REST)

- La app hoy envía el ACK con `source: "sgi-comando"`, así que cm-socket lo reenvía a la misma URL: `/api/internal/socket/acks`.
- `SocketAckResource` busca el id en `obsint_agent_message_recipient`. **Si no existe**, lo busca en `communication_chat_message` y valida que `channel == persona.<persona_id>` de la fila. Luego aplica `CommunicationReceipts` con `via = SOCKET_ACK`. Es un cambio aditivo; el camino de OBSINT queda igual.
- Por REST, la 0044 con `via = OPERATOR_API` es el recibo auditado.
- Reglas iguales a `ObsintMessageReceipts.applyState`: el estado nunca retrocede, `REJECTED` solo por el socket, y una fecha futura de más de 5 min se reemplaza por `now`.
- Al pasar a `READ` una fila `TWO_WAY` se descuenta `agent_unread` de la conversación.

### 8.4 Respuesta del agente (0043)

1. `context.employee()`; la conversación debe ser suya y tener `agent_visible = true`.
2. Validar que esté `OPEN` y que el agente tenga un turno vigente.
3. Idempotencia: si ya existe `(conversation_id, client_message_id)`, devolver esa fila.
4. Insertar la fila `IN/REPLY` (`status = SENT`, `visible_to_agent = true`) y vincular los adjuntos.
5. Actualizar la conversación: `owner_unread + 1` y el último mensaje.
6. Después del commit, si el canal web está activo, publicar `com.respuesta` en el canal del dueño (§9.2). La campana la toma por consulta.

### 8.5 Lectura en Comando (W11)

Marca `read_by_owner_at`, pone `owner_unread = 0` y toma un nuevo `change_seq`. Si el agente está en línea, se le publica `com.leido` para que la app pinte ✓✓ en sus respuestas. Este evento no lleva push.

### 8.6 Turno

`CommunicationRecipients.shiftOf(employeeIds, now)` devuelve, por empleado, el turno vigente, el próximo o el último, con la misma base de `operational_assignment` + `shift_occurrence` + `post` + `point` que `ObsintAgentRecipients.onShift`, pero filtrando por compañía en lugar de por punto. Lo usan W04, W06, W08, la 0040 (`canReply`) y la 0043.

La consulta tiene dos ramas, porque `ObsintAgentRecipients.onShift` solo cubre al agente:

| Empleado | Turno | Compañía y referencia |
|---|---|---|
| Agente | `shift_occurrence.post_id` → `post` → `point` | `point.company_id`; punto y puesto |
| Supervisor | `shift_occurrence.coordination_post_id` → `coordination_post` | `coordination_post.company_id`; puesto de coordinación y la ruta de `shift_occurrence.supervision_route_id` (o la ruta activa del puesto) |

En ambas ramas, el turno cuenta si la asignación no está `REMOVED` y `starts_at <= now < ends_at`. `canReply` del Supervisor usa la misma regla.

### 8.7 Limpieza de adjuntos huérfanos

Un `@Scheduled` cada hora borra los adjuntos que siguen en `status = 'UPLOADED'` después de `sgi.communication.orphan-attachment-hours` (24 h). Primero elimina el objeto de MinIO con `StorageService.delete` y después la fila.

### 8.8 Configuración (`application.properties`)

```properties
sgi.communication.enabled=${SGI_COMMUNICATION_ENABLED:false}
sgi.communication.broadcast-room-name=${SGI_COMMUNICATION_BROADCAST_ROOM_NAME:Cajamarca}
sgi.communication.event=com.mensaje
sgi.communication.dispatch-every=5s
sgi.communication.dispatch-batch-size=50
sgi.communication.max-recipients=500
sgi.communication.socket-retry-ttl-hours=24
sgi.communication.push-ttl-hours=24
sgi.communication.operator-initial-sync-days=7
sgi.communication.orphan-attachment-hours=24
sgi.communication.attachments.max-files=5
sgi.communication.attachments.max-image-mb=5
sgi.communication.attachments.max-file-mb=20
sgi.storage.communication-bucket=${SGI_STORAGE_COMMUNICATION_BUCKET:sgi-communication}
%test.sgi.storage.communication-bucket=sgi-communication-test
```

El socket (`sgi.socket.*`) y el push (`sgi.push.*`) usan la configuración que ya existe. No hay variables nuevas para cm-socket.

---

## 9. Socket (cm-socket)

cm-socket no necesita cambios de código. Solo enruta por canal; los cambios están en Comando y en la app.

### 9.1 Canal del agente: `persona.<personaId>`

| Evento | Cuándo | Payload |
|---|---|---|
| `com.mensaje` | Nuevo `TWO_WAY` o `ONE_WAY` | Ver abajo |
| `com.leido` | Comando leyó las respuestas del agente | `{ "conversationId":"…", "upTo":"<messageId>", "readAt":"…" }` |
| `com.conversacion` | Cierre o reapertura | `{ "conversationId":"…", "status":"CLOSED" }` |

```json
// TWO_WAY: el envelope del gateway lleva "id" = messageId
{ "messageId":"…", "type":"DIRECT", "conversationId":"…",
  "from":"Rubén Espinoza • Presidente", "text":"…", "sentAt":"…", "replyAllowed":true,
  "pointName":"Acceso Principal", "postName":"Guardia",
  "attachments":[{ "attachmentId":"…", "kind":"IMAGE", "originalName":"…", "contentType":"image/jpeg", "size":1234 }] }

// ONE_WAY: sin conversationId, sin nombre, sin cargo, sin usuario
{ "messageId":"…", "type":"BROADCAST", "roomId":"<Cajamarca>", "from":"Cajamarca",
  "text":"…", "sentAt":"…", "replyAllowed":false, "attachments":[…] }
```

- **Comunicado Oficial (V197).** Todo mensaje trae además `official`, `blocking`, `signatureRequired` (booleanos) y `officialDocumentId` (primer PDF adjunto, o `null`). Solo lo envían los usuarios de DHO/IDENT con cargo Presidente, Gerente General o Director Nacional de Operaciones (`sgi.communication.official-roles`: PRESIDENTE, GERENCIA_GENERAL, DIRECTOR_OPERACIONES_NACIONAL, DIRECTOR_NACIONAL), según el Rol principal del usuario. En el selector UAT (sin IDENT), solo presidente, ggeneral y don. SGI Operador:
  - `blocking=true`: bloquea toda la app hasta que el empleado abra el PDF `officialDocumentId`.
  - `signatureRequired=true`: al abrir el PDF ofrece la firma digital.
  - ambos: la app queda bloqueada hasta abrir el PDF **y** firmarlo.
  - `blocking` o `signatureRequired` solo llegan con `official=true`. No dependen de los adjuntos: el comunicado puede venir sin PDF (`officialDocumentId=null`).
- **ACK de la app:** `{"type":"ack","ref":"<messageId>","source":"sgi-comando","channel":"persona.<id>","status":"DELIVERED|READ"}`. Es igual al de OBSINT; el backend lo enruta según §8.3.
- **Las respuestas del agente nunca viajan por el socket.** cm-socket no tiene autenticación. Las respuestas van siempre por la 0043, que sí está autenticada.

### 9.2 Canal web del dueño (fase 2)

Hoy el frontend no abre ningún WebSocket. En el MVP la web usa polling con W14.

En la fase 2, la web se suscribe a `comando.com.<ownerKey>`. `ownerKey` es el `persona_id` del usuario, o los primeros 32 hex del `sha256` del principal si no tiene persona; nunca el correo. Los eventos son:
- `com.respuesta`: `{ "conversationId":"…", "messageId":"…" }`
- `com.recibo`: `{ "conversationId":"…", "messageId":"…", "status":"READ" }`

Estos eventos llevan **solo ids, sin texto**, porque el canal no está autenticado. Al recibirlos, la web consulta W07 y W09 con su token.

Se publican con `SocketPublisher` (`source = sgi-comando`). Hace falta agregar el origen de la web a `CM_SOCKET_CORS_ORIGINS` solo si se usa la API REST de cm-socket desde el navegador; para el WebSocket no hace falta.

---

## 10. Notificaciones push

### 10.1 Al agente: FCM

- Se reutiliza `PushPublisher.send(topic, event, id, payload, ttl)`: topic `persona.<personaId>`, evento `com.mensaje`, mensaje solo de datos y prioridad `HIGH`.
- `data.recipientId` lleva el `messageId` para reutilizar el parser de la app. La TTL es de 24 h (`sgi.communication.push-ttl-hours`).
- Se envía una vez, cuando el gateway acepta la publicación (§8.2). Un fallo solo queda registrado en `push_error`.
- `data.payload` es el mismo JSON de §9.1. Por eso el push `ONE_WAY` tampoco lleva datos del remitente.

**En la app (`CoordinatorPushService`):**
- Aceptar `event = com.mensaje` además de `obsint.mensaje`.
- Canal Android nuevo `communication_messages` ("Comunicación", `IMPORTANCE_HIGH`).
- Título: `from` ("Rubén Espinoza • Presidente" o "Cajamarca"). Cuerpo: el texto, o "📷 Imagen" / "📎 Archivo" si solo trae adjuntos.
- Agrupar por `conversationId` o `roomId` con `MessagingStyle`.
- Al tocarla, se abre el chat de esa conversación o sala.
- No se muestra si la app está en primer plano; eso ya existe con `isInForeground`.
- El push se ignora si el `channel` no es el topic suscrito; eso también ya existe.

### 10.2 Al usuario de Comando

- **MVP:** la campana de `/api/notifications` (§6) se refresca cada 60 s, como hoy. Además, W14 cada 15 s mientras la pantalla está abierta.
- **Fase 2:** el canal web del socket (§9.2) y, de forma opcional, la Notification API del navegador cuando la pestaña está abierta pero sin foco. Web Push queda fuera del alcance.

---

## 11. Adjuntos en MinIO

| Aspecto | Definición |
|---|---|
| Bucket | `sgi-communication` (`sgi.storage.communication-bucket`). Se agrega `StorageService.communicationBucket()`; el bucket se crea solo, como los demás. |
| Clave | `communication/<instanceCountryId>/<yyyy>/<MM>/<attachmentId>.<ext>`. No incluye ningún dato del remitente, por el anonimato. |
| Subida | Web: W05. App: 0045. Ambos usan multipart con `metadata` + `files` e idempotencia por `uploadBatchId` y `clientAttachmentId`. |
| Validación | Tipo real con `ImageSniffer` (JPG, PNG, WebP) y firma de PDF (`%PDF`) y Office (ZIP `PK`). La detección de PDF y Office es código nuevo: `ImageSniffer` solo cubre imágenes. Tamaño: imagen hasta 5 MB, archivo hasta 20 MB. Máximo 5 por mensaje. El `sha256` se recalcula con `Digests` y debe coincidir. |
| Envío a N agentes | Un solo objeto en MinIO enlazado al envío (`message_id`). No se copia por destinatario. |
| Lectura | Siempre por un endpoint autenticado (W12 o 0046), que valida dueño o destinatario. **No** se usan URLs públicas ni prefirmadas. |
| Fallo de MinIO | `StorageUnavailableException` → 503 con mensaje. El envío no se crea con adjuntos a medias. |
| Limpieza | Los huérfanos se borran a las 24 h (§8.7). |

---

## 12. Frontend de SGI: Comando

Sin cambios de autenticación: todo pasa por `request()` y `multipartRequest()` de `src/api.ts`.

| Archivo | Cambio |
|---|---|
| `src/App.tsx` | Agregar `: active === 'Comunicación' ? <Comunicacion /> :` a la cadena de páginas. Hoy cae en `Placeholder`. |
| `src/components/Sidebar.tsx` | Sin cambios: "Comunicación" ya está entre Requerimientos y Recurso Humano. El menú solo filtra el perfil `monitor`, así que el perfil web `supervisor` también vería la opción. Como el Supervisor no tiene acceso (§5.1), hay que ocultarla para ese perfil o mostrarla deshabilitada cuando W01 responda 403. |
| `src/components/Notifications.tsx` + `App.openNotification` | Sumar `'Comunicación'` a la unión de `destination` y navegar a la conversación. |
| `src/communication/communicationApi.ts` | Cliente W01–W15, con tipos al estilo de `obsintApi.ts` (`errorText`, `ApiError`). |
| `src/pages/Comunicacion.tsx` | La página: KPIs, filtros, lista y panel derecho. |
| `src/communication/ConversationList.tsx` | Buscador, avatar, último mensaje, hora, insignia de no leídos y ✓✓. |
| `src/communication/ComposePanel.tsx` | Los 3 pasos de "Redactar mensaje". |
| `src/communication/RecipientsTable.tsx` | Tabla con "seleccionar todo", búsqueda y etiqueta "En turno" / "Fuera de turno". Este componente no existe hoy. |
| `src/communication/ChatPanel.tsx` | Cabecera, burbujas con etiqueta Anónimo/Bidireccional, ✓✓, respuestas, adjuntos y caja de texto (W10). |
| `src/communication/communication.css` | Estilos con prefijo `com-`. |

- **Base para copiar:**
  - `Supervisiones.tsx`: `Metric`, `FilterAccordion`, `SearchableSelect` en cascada y fechas; hay que sumar el filtro de Cliente.
  - `ObsintCommPanel.tsx`: selección de agentes, límite de 500 caracteres y estados de entrega.
  - `lib/evidenceUpload.ts` (`pickPhotos`, sha256) y `api.multipartRequest` para los adjuntos.
- **Polling:** W14 cada 15 s con la pestaña visible. Si hay cambios, refrescar W07 y el chat abierto (W09). Al abrir un chat con respuestas sin leer, llamar W11.
- **Estado vacío:** el panel de la imagen 1, con el botón "Redactar mensaje".

---

## 13. App SGI: Operador

Sigue las reglas de `.regla/`.

| Tema | Cambio |
|---|---|
| Interconexiones | Constantes 0040–0046 en `SgiOprInterconnectionCatalog` y métodos en `ReliefClient`, todos resueltos por CORE. |
| Almacenamiento | `CommunicationDb` con **SQLiteOpenHelper** (Room requiere un CR), con tablas `conversation`, `message`, `attachment` y `outbox`. Hoy los mensajes están en SharedPreferences con 24 h, lo que no sirve para chats. |
| Sincronización | 0041 con cursor (`change_seq`). Se ejecuta en el `welcome` del socket, al abrir la app, al entrar a Comunicación y con pull-to-refresh. |
| Socket | `CoordinatorSocket.handle` debe atender `com.mensaje`, `com.leido` y `com.conversacion`, y enviar el ACK con `ref = messageId`. |
| Push | §10.1. |
| Lista de salas | `CommunicationRoomsActivity` muestra Cajamarca (0040, fija primero), luego Monitor Consola (0037), luego las conversaciones `DIRECT` por último mensaje. |
| Chat | `CoordinatorMessagesActivity`, o una activity nueva:<br>• Caja de texto, botón de enviar, adjuntar y cámara, visibles solo si `canReply`.<br>• Si `replyBlockedReason = FUERA_DE_TURNO`: "Podrás responder cuando estés en turno".<br>• En Cajamarca: la barra de solo lectura actual, con texto propio.<br>• Burbujas de salida con estado (⏱ pendiente, ✓ enviado, ✓✓ leído).<br>• `windowSoftInputMode = adjustResize`. |
| Envío offline | Cola de envío con `clientMessageId` y `clientAttachmentId`. Primero se suben los adjuntos (0045) y luego el mensaje (0043). Se reintenta en la sincronización. Un 409 `FUERA_DE_TURNO` se muestra como error del mensaje, sin reintentar. |
| Supervisores (decisión 8) | Comunicación funciona igual que para el agente. Hoy está apagado para el Supervisor; los cambios son:<br>• `CoordinatorMessagesLive.enabled()`: aceptar `Profile.SUPERVISOR` además de `AGENT`. Con eso se abren el socket `persona.<personaId>` y la suscripción al topic FCM (`CoordinatorPush.syncSubscription`).<br>• `SupervisorMoreActivity`: habilitar la opción `supMenuCommunication` (hoy deshabilitada como "próximamente") y abrir `CommunicationRoomsActivity`, con el contador de no leídos.<br>• Tarjeta de mensajes sin leer en el inicio del Supervisor, como `CoordinatorMessagesUi.bindHomeCard` del agente.<br>• `CommunicationRoomsActivity`: para el Supervisor no se pide la 0037 o se acepta vacía; muestra Cajamarca y sus conversaciones.<br>• Cerrar sesión: el mismo `unsubscribe` del topic y la misma limpieza del almacenamiento local que el agente.<br>• Textos: "Podrás responder cuando estés en turno" aplica igual. |
| Proceso | La base 0.14.0 está FROZEN, así que se necesita `docs/CHANGE_REQUEST_*.md`. Además: registrar la decisión (DEC-SGI_OPR-018), actualizar `API_CATALOG.md`, `INTERCONNECTIONS.md` y `CHANGELOG.md`, subir el versionCode y correr `assembleDebug` y `lintDebug`. No hay CR para Firebase; conviene regularizarlo. |

---

## 14. Riesgos y observaciones

| Riesgo | Mitigación |
|---|---|
| cm-socket sin autenticación: cualquiera puede escuchar `persona.<id>` | Ya existe y ya está documentado. El texto viaja como en OBSINT. El canal web no lleva texto. **Fase 3:** ticket firmado por Comando para conectarse y suscribirse. |
| Topic FCM sin autenticación | Ya está documentado. **Fase 3:** registrar el token del dispositivo en Comando y enviar por token. |
| `X-Persona-Id` sin token en las rutas del operador | Es el mecanismo actual (`PersonaAuthenticationMechanism`) y los endpoints nuevos lo heredan. Con él, quien conozca un `persona_id` podría leer chats. **Recomendado:** evaluar desactivarlo fuera de local/UAT o exigir IDENT en `/communication` (decisión de arquitectura aparte). |
| Fuga de anonimato | Pruebas específicas (§15). Los DTO de Operador se arman sin campos de remitente para `ONE_WAY`. Código revisado. |
| Envíos masivos ("Todos") | Tope de 500 destinatarios, inserción en lote y lotes de 50 en la cola de entrega. Las métricas `sgi_socket_publish_total` y `sgi_push_send_total` ya existen. |
| Clases compartidas de una línea congelada | Solo cambios aditivos: la sobrecarga de `SocketPublisher`, el enrutamiento alterno de `SocketAckResource` y el filtro de la 0037. El despachador OBSINT no se toca. |

---

## 15. Pruebas

Se siguen los patrones de `ObsintSocket*Test` y `OperatorMessagesTestAccess`.

- **Anonimato:**
  - El payload del socket, el push, la 0040, la 0041, la 0042 y la 0046 de un `ONE_WAY` no contienen `conversationId`, `sender*`, `owner*` ni el nombre o cargo del remitente.
  - El agente no ve `ONE_WAY` en su conversación 1 a 1.
- **Conversaciones:**
  - Buscar o crear concurrente: dos envíos simultáneos dejan una sola conversación.
  - `agent_visible` solo cambia con `TWO_WAY`.
- **Visibilidad en Comando:**
  - El usuario A no ve, no lee y no descarga nada del usuario B (404).
  - KPIs por dueño.
- **Alcance:** compañía fuera de alcance → 403. `employeeId` de otra compañía → 400.
- **Supervisor en la app:**
  - Con token `SGI_OPR` y rol `SUPERVISOR_SEGURIDAD`, la 0040–0046 responden igual que al agente.
  - W04 lo lista con `coordinationPostName` y la etiqueta de turno de su puesto de coordinación. El filtro de punto lo incluye solo si su ruta cubre ese punto.
  - La 0043 se acepta en su turno de coordinación y da 409 `FUERA_DE_TURNO` fuera de él.
  - Recibe `ONE_WAY` en Cajamarca sin datos del remitente.
  - La 0037 sigue sin devolverle Monitor Consola.
  - En `/api/communication` (web) recibe 403.
- **Turno:**
  - W04 etiqueta bien `EN_TURNO` y `FUERA_DE_TURNO`.
  - La 0043 fuera de turno da 409 `FUERA_DE_TURNO`.
  - `canReply` cambia al empezar y terminar el turno.
- **Idempotencia:** W05, W06, W10, la 0043 y la 0045 repetidos no duplican nada.
- **Despacho:** ACCEPTED, REJECTED y UNAVAILABLE con backoff, el fin de los reintentos por TTL sin pasar a FAILED, y `NO_PERSONA_LINK`.
- **Recibos:**
  - El ACK del socket se enruta a OBSINT o a Comunicación según el id.
  - Un canal distinto da 409.
  - El estado nunca retrocede.
  - La 0044 ignora ids ajenos.
- **Adjuntos:**
  - Tipo real distinto al declarado → 400.
  - `sha256` incorrecto → 400.
  - Sobre el límite → 400.
  - MinIO caído → 503.
  - Descarga ajena → 404.
  - Limpieza de huérfanos.
- **Autenticación:**
  - El token `SGI_OPR` en `/api/communication` da 403 (`IdentAccessFilter`).
  - Sin rol en W* da 403.
  - Sin rol de operador en la 0040–0046 da 403.
- **Compatibilidad:** la 0037 no lista Cajamarca, y los flujos OBSINT existentes siguen pasando sus pruebas.

---

## 16. Fases

| Fase | Contenido | Resultado |
|---|---|---|
| **0. Contratos** | Este documento aprobado; OpenAPI de W01–W15 y de la 0040–0046; registro de la 0040–0046 en CORE (SITC); CR de la app | Contratos congelados |
| **1. MVP** | Backend: V152, servicios W*, servicios 0040–0046, cola de entrega, recibos, push y adjuntos en MinIO. Web: la pantalla completa con polling y la campana. App: SQLite, salas y chats, respuesta en turno, adjuntos y push. | Flujo completo de punta a punta en DEV |
| **2. Tiempo real web** | Canal `comando.com.<ownerKey>` (§9.2) y avisos del navegador | Sin polling mientras el socket esté arriba |
| **3. Endurecimiento** | Autenticación en cm-socket (ticket), push por token de dispositivo, decisión sobre `X-Persona-Id`, retención y reportes | Listo para producción |

### Orden sugerido dentro del MVP

1. Migración V152 y entidades.
2. `CommunicationRecipients` (turno y referencia, agentes y supervisores) con W02 y W04.
3. W05 + `CommunicationAttachments` (MinIO).
4. W06, W10 y `CommunicationDispatcher`, con la sobrecarga de `SocketPublisher`.
5. La 0040–0046 + `CommunicationReceipts` + el enrutamiento de `SocketAckResource` + el filtro de la 0037.
6. W03, W07–W09, W11–W15 y la campana.
7. Frontend.
8. App.
9. Pruebas de punta a punta en DEV con cm-socket y FCM.

---

## 17. Interconexiones a registrar en CORE

Solo las consume SGI: Operador. La web de SGI: Comando llama a su backend directamente, sin interconexiones.

Datos comunes de las siete:

| Campo | Valor |
|---|---|
| Origen → destino | `SGI_OPR` → `SGI_COM` |
| Tipo / modo / protocolo | `REST_API` / `SYNC` / `HTTPS` |
| Contrato | `v1` |
| Dueño de los datos | `SGI_COM` |
| Autenticación | `Authorization: Bearer <token IDENT aud=SGI_OPR>`, con `X-Persona-Id`, `X-Interconnection-Id` y `X-Interface-Id`, como el resto de la API del operador |
| Roles | `AGENTE_SEGURIDAD` y `SUPERVISOR_SEGURIDAD` |

| Interconexión | Interfaz | Método | Ruta | Para qué | Idempotencia |
|---|---|---|---|---|---|
| `SGI_OPR_SGI_COM_0040_v001` | `…_0040_IF01` | GET | `/api/v1/operator/communication/conversations` | Sala Cajamarca y conversaciones directas | — |
| `SGI_OPR_SGI_COM_0041_v001` | `…_0041_IF01` | GET | `/api/v1/operator/communication/sync?cursor=` | Cambios desde el cursor | — |
| `SGI_OPR_SGI_COM_0042_v001` | `…_0042_IF01` | GET | `/api/v1/operator/communication/conversations/{id}/messages?before=&limit=` | Historial paginado | — |
| `SGI_OPR_SGI_COM_0043_v001` | `…_0043_IF01` | POST | `/api/v1/operator/communication/conversations/{id}/messages` | Respuesta del empleado (solo en turno) | `Idempotency-Key` = `clientMessageId` |
| `SGI_OPR_SGI_COM_0044_v001` | `…_0044_IF01` | POST | `/api/v1/operator/communication/receipts` | Recibos DELIVERED/READ en lote | Natural: el estado no retrocede |
| `SGI_OPR_SGI_COM_0045_v001` | `…_0045_IF01` | POST (multipart) | `/api/v1/operator/communication/attachments` | Subir adjuntos a MinIO | `Idempotency-Key` = `uploadBatchId` |
| `SGI_OPR_SGI_COM_0046_v001` | `…_0046_IF01` | GET (binario) | `/api/v1/operator/communication/attachments/{id}/content` | Descargar adjunto | — |

Sin cambio de ID: la 0037 (`GET /api/v1/operator/messages/rooms`) mantiene su contrato; solo deja de listar la sala Cajamarca, que no existía antes.

Sin registro en CORE: el socket (`com.mensaje`, `com.leido`, `com.conversacion` en `persona.<personaId>`) y el push FCM, igual que en OBSINT.
