# SGI: Comando — Creación de incidentes desde SGI_CCC (plan e instructivo)

**Estado:** servicios de Comando implementados, integración con los demás sistemas pendiente · **Actualizado:** 2026-12-02 · **Base:** API cliente v1 (`docs/CLIENT_API_V1.md`, `clientapi/`, V195)

| Dato | Valor |
|---|---|
| Origen → destino | `SGI_CCC` (SGI: Client Command Center) → `SGI_COM` |
| System of Record | `SGI_COM`. La novedad vive en `operator_operational_report` y la foto en `evidence_object`, igual que las del Operador. |
| Tipo | REST síncrono. Es la **primera escritura** de la API cliente después del chat de punto (`SGI_CCC_SGI_COM_0011`). |
| Interconexiones nuevas | `SGI_CCC_SGI_COM_0012_v001` (catálogo), `0013_v001` (crear), `0014_v001` (foto) y `0015_v001` (seguimiento) |
| Modelo a copiar | `ClientPointChatResource` + `PointChatActions` para escribir con `Idempotency-Key` sobre `ClientApiGuard`. Para la foto, `OperatorEvidenceResource` + `EvidenceUploadContract`. |

> **Numeración.** Del `0001` al `0011` ya estaban en uso. Los incidentes usan del `0012` al `0015`: se propusieron como `0015`–`0018` para dejar `0012`–`0014` a Comunicación, y el 2026-12-03 se renumeraron para que la secuencia no tenga huecos. Comunicación pasa a `0016`–`0018` (`docs/PLAN_COMUNICACION_SGI_CLIENTE.md`). Confirma con CORE que estén libres antes de registrarlos.

---

## 0. Decisiones

| # | Decisión | Propuesta | Por qué |
|---|---|---|---|
| D1 | ¿En qué estado nace el incidente? | `CONFIRMED`, igual que los que crea la Consola (`source = SGI_COMANDO`). | Entra directo a la bandeja de Novedades de la Consola para que el coordinador lo **apruebe** (→ STC). No pasa por la validación entre agentes (`PENDING`), que solo aplica a lo que viene del app Operador. |
| D2 | ¿Qué `source` lleva? | Valor nuevo: `SGI_CCC`. | Distingue el origen en reportes, SMC y en la propia Consola. Obliga a tocar el `CHECK` `ck_operator_report_origin_context` (§3). |
| D3 | ¿Se crea también un `incident_notification` (formulario de Consola, código `INC-AAAA-nnnnnn`)? | **No.** Solo la novedad en `operator_operational_report`. | `incident_notification` es el expediente interno de Comando (sanción, cobertura, resolución). El coordinador lo abre desde la novedad si hace falta, como hoy con las del Operador (`operationalReportId`). |
| D4 | ¿Qué roles del CCC pueden crear? | `PRESIDENCIA`, `DIRECTOR_NACIONAL`, `DIRECTOR_ZONA`, `COORDINADOR_COMPANIA`, `ASISTENTE_OPERACIONES`. `CLIENTE` sigue en `403 ROLE_NOT_ENABLED` hasta la fase 2. Configurable con `sgi.client-api.incidents.roles`. | Es la misma regla que la lectura. |
| D5 | ¿`X-User-Email` es obligatorio? | **Sí**, en `0013` y `0014`. | Es el *owner* que STC necesita al aprobar, y queda en `username` y en la traza. |
| D6 | **Coordenadas** | **Obligatorias**, en la novedad: `latitude`, `longitude` y `accuracyM` (opcional). Se guardan en columnas nuevas de `operator_operational_report` (§3.1). | En el Operador las coordenadas **no viven en la novedad**: se toman de su foto (`evidence_object.latitude/longitude`; ver el comentario en `OperatorReportResource.SELECT`). Como en el CCC la foto es opcional, la ubicación tiene que ir en la novedad para no perderse cuando no hay foto. |
| D7 | **Imágenes** | **Opcionales.** Como máximo 1 foto, igual que el Operador (`photo_count` entre 0 y 1). Se sube aparte con `0014`, igual que el Operador (primero la novedad, después la foto). | Mantiene el mismo modelo y las mismas pantallas: la Consola ya muestra la foto de una novedad (`OperationalEvidenceResource.operationalReportPhotos`) y el aviso `MISSING` si se declaró pero no llegó. Si se quieren más fotos, el `CHECK` de `photo_count` se amplía en V196. |
| D8 | ¿Tipos permitidos? | Solo `INCIDENT`. | Hallazgos y vulnerabilidades se quedan para los agentes y la Consola. |

---

## 1. Servicios (una interconexión por servicio)

Todos usan la misma seguridad que IF01–IF11 (`ClientApiGuard.run`): token M2M de IDENT, encabezados `X-*`, límite por usuario, alcance de la persona y registro en `client_api_access`.

| Interconexión | Método y ruta | Uso |
|---|---|---|
| `SGI_CCC_SGI_COM_0012_v001` | `GET /api/v1/client/incidents/catalog` | Taxonomía vigente: categorías, subcategorías, tipos y severidades (`incident_*_catalog`, solo activos). |
| `SGI_CCC_SGI_COM_0013_v001` | `POST /api/v1/client/incidents` | Crea el incidente **con coordenadas**. Exige `Idempotency-Key` = `clientRequestId`. |
| `SGI_CCC_SGI_COM_0014_v001` | `POST /api/v1/client/incidents/{reportId}/photo` (multipart) | **Opcional.** Sube la foto del incidente que declaró `photoCount = 1`. Es idempotente por `clientEvidenceId`. |
| `SGI_CCC_SGI_COM_0015_v001` | `GET /api/v1/client/incidents/requests?page=&size=` y `GET .../requests/{clientRequestId}` | Seguimiento de lo que creó **ese usuario** (`X-User-Subject`) en cualquier estado, con coordenadas y la URL firmada de la foto. IF01 solo muestra `APPROVED` y `FINALIZED`. |

### 1.1 `POST /api/v1/client/incidents` (0013)

```json
{
  "clientRequestId": "6f1c2c1e-3a3b-4b7e-9d55-0e1f3c9a7b21",
  "pointId": "uuid del punto (debe estar en el alcance)",
  "postId": "uuid del puesto (opcional, debe ser del punto)",
  "categoryId": "uuid de incident_category_catalog",
  "subcategoryId": "uuid de incident_subcategory_catalog (de esa categoría)",
  "incidentTypeId": "uuid de incident_type_catalog (opcional, de esa subcategoría)",
  "severity": "LOW | MEDIUM | HIGH | CRITICAL",
  "title": "máximo 200 caracteres",
  "description": "máximo 2000 caracteres",
  "occurredAt": "2026-12-01T14:30:00Z",
  "location": {
    "latitude": -0.180653,
    "longitude": -78.467838,
    "accuracyM": 12.5,
    "source": "DEVICE | MAP"
  },
  "photoCount": 0
}
```

Validaciones (`400 INVALID_PARAMETER` con `fields`):

- `clientRequestId` es un UUID y es igual a `Idempotency-Key`.
- `occurredAt` no está más de 5 min en el futuro ni tiene más de 7 días (`sgi.client-api.incidents.max-age-days`).
- **`location.latitude`** está entre -90 y 90 y **`location.longitude`** entre -180 y 180. Los dos son obligatorios y no pueden ser `0,0`.
- `accuracyM`, si viene, está entre 0 y 10 000.
- `location.source` es `DEVICE` (GPS del navegador o del celular del usuario) o `MAP` (punto elegido en el mapa del CCC). Si no viene, se toma `DEVICE`.
- **Coordenadas lejos del punto:** no se rechazan, se marcan. Si la distancia al centro de los puestos del punto (el mismo `POSTS_CENTROID` de IF02) supera el radio de la instancia (`operational_setting`, 50 m por defecto, V58), se guarda `location_flag = OUT_OF_RADIUS` y la Consola lo muestra como aviso. Mismo criterio que `OperatorEvidenceResource.flags`.
- `photoCount` es 0 o 1. Si no viene, se toma 0.
- La categoría, subcategoría y tipo están activos, son de la Instancia País y la cadena es coherente. Reutiliza `IncidentCatalogService.canonicalize`.
- `pointId` debe ser un punto del alcance (`ClientPointQueries`). Si no existe o está fuera del alcance: `404 NOT_FOUND`. Si viene `postId`, debe pertenecer al punto; si no, `400`.

Respuestas:

| HTTP | Cuándo | Cuerpo |
|---|---|---|
| `201` | Creado | `{ "id", "clientRequestId", "status": "CONFIRMED", "source": "SGI_CCC", "pointId", "location": {…, "flag"}, "photoCount", "photoStatus": "NONE \| MISSING", "createdAt" }` |
| `200` | Reintento con la misma llave **y** el mismo contenido | La misma respuesta del primer intento (no duplica) |
| `409 IDEMPOTENCY_CONFLICT` | Misma llave con otro contenido (`payload_hash` distinto) | Error estándar |
| `400`, `401`, `403`, `404`, `429`, `503` | Igual que el resto de la API cliente (`CLIENT_API_V1.md` §3) | Error estándar |

### 1.2 `POST /api/v1/client/incidents/{reportId}/photo` (0014, opcional)

Usa `multipart/form-data` con el mismo formato que `EvidenceUploadContract` del Operador:

- parte `metadata` (JSON):

  ```json
  {
    "clientEvidenceId": "uuid generado por el CCC",
    "capturedAt": "2026-12-01T14:31:00Z",
    "sha256": "hex de 64 caracteres del archivo",
    "latitude": -0.180653, "longitude": -78.467838, "accuracyM": 12.5
  }
  ```

  Las coordenadas de la foto son opcionales. Si no vienen, se copian las de la novedad.
- parte `file`: un archivo `image/jpeg`, `image/png` o `image/webp` de **5 MB como máximo** (el `CHECK` de `evidence_object.size_bytes`).

Reglas:

- `reportId` tiene que ser una novedad `source = SGI_CCC` creada por el **mismo** `X-User-Subject` (se busca en `client_incident_request`). Si no: `404`.
- La novedad tiene que haber declarado `photoCount = 1` y seguir en `CONFIRMED`. Si ya fue aprobada o descartada: `409 REPORT_CLOSED`.
- El sha256 se recalcula en Comando. Si no coincide: `400 CHECKSUM_MISMATCH`.
- Si se reenvía el mismo `clientEvidenceId` con el mismo sha256, responde `200 ALREADY_STORED`. Con otro sha256: `409`.
- Si ya tiene una foto con otro `clientEvidenceId`: `409 PHOTO_LIMIT`.
- Tipo no permitido: `415 UNSUPPORTED_MEDIA_TYPE`. Más de 5 MB: `413 PAYLOAD_TOO_LARGE`.
- Respuesta `201`: `{ "evidenceId", "clientEvidenceId", "status": "STORED", "flags": [] }`. La foto se ve después con IF08 (URL firmada) o en `0015`.

---

## 2. IDENT y OpenBao: qué configurar

### 2.1 Cómo se valida hoy (no cambia)

`ClientApiGuard.authenticate` → `IdentTokenVerifier.verifyService(token, "SGI_CCC_SGI_COM_00nn")`. El JWT RS256 se valida con el **JWKS de IDENT**. **Comando no lee ningún secreto de OpenBao para esta entrada.** Solo exige estas condiciones:

- `aud = SGI_COM` y `exp` vigente;
- `client_id` presente, `program_code = SGI_CCC` y sin `identity_id` (es un token de servicio);
- en `groups`, la referencia de la interconexión llamada, **sin** la versión.

### 2.2 Pasos en IDENT (los hace el equipo de IDENT, a pedido del CCC)

1. Abre la credencial de integración `client_credentials` que el CCC **ya usa** para IF01–IF11. No hace falta crear otra.
2. Agrega a sus grupos (`groups`) estos cuatro: `SGI_CCC_SGI_COM_0012`, `SGI_CCC_SGI_COM_0013`, `SGI_CCC_SGI_COM_0014` y `SGI_CCC_SGI_COM_0015`.
3. Verifica que el token siga saliendo con `aud = SGI_COM` y `program_code = SGI_CCC`.
4. Prueba: pide un token con esa credencial y decodifícalo (sin publicarlo en ningún lado). Los cuatro grupos nuevos deben aparecer en `groups`.

> Si IDENT exige grupos distintos para lectura y escritura, `0013` y `0014` pueden ir en una credencial aparte del CCC. Comando no cambia: solo mira el grupo y el `program_code`.

### 2.3 Pasos en OpenBao

| Dónde | Qué | ¿Nuevo? |
|---|---|---|
| OpenBao del CCC / IDENT | `client_secret` de la credencial del CCC, en la ruta a la que apunta el `CREDENTIAL_REF` del binding de CORE (`vault:kv/data/...`, campo `value`). | **No**, es la misma de IF01–IF11. Solo hay que crearla si en el paso 2.2 se decidió usar una credencial aparte para escribir. |
| OpenBao de Comando (AppRole `sgi-com-*`) | Nada nuevo. `SGI_VAULT_*` sigue igual. Las fotos van a MinIO con las credenciales que Comando ya tiene. | No |
| `.env.secretos` de Comando | Nada nuevo. `SGI_CLIENT_API_MEDIA_KEY` (la que ya existe) firma también la URL de la foto en `0015`. | No |

Si se crea una credencial aparte:

1. Guarda el secreto en el KV v2 del ambiente, por ejemplo `kv/<ambiente>/sgi-ccc/ident/<client_id>` con el campo `value`. Usa la convención de rutas que ya tenga el CCC.
2. Da lectura de esa ruta **solo** a la política del AppRole del CCC.
3. Pon esa referencia (`vault:kv/data/...`) como `CREDENTIAL_REF` de los bindings `0013` y `0014` en CORE (paso 4.2).
4. Nunca pongas el secreto en Git, en el `.sitcpack` ni en Markdown.

---

## 3. Base de datos: qué tablas se tocan

Migración nueva: **`V203__client_incident_requests.sql`** (la última es V202). Es aditiva: columnas nullable, un `CHECK` ampliado y una tabla nueva.

### 3.1 `operator_operational_report`: columnas y restricciones

| Cambio | Detalle |
|---|---|
| **Coordenadas en la novedad** (nuevo) | `latitude`, `longitude`, `accuracy_m`, `location_source`, `location_flag`. Son nullable: las novedades del Operador las siguen tomando de su foto. |
| **`CHECK` `ck_operator_report_origin_context`** | Hoy solo `SGI_COMANDO` puede venir sin `assignment_id` ni `employee_id` (V135). Hay que permitir también `SGI_CCC`. |
| **`CHECK` de coordenadas para `SGI_CCC`** | Una novedad del CCC siempre lleva latitud y longitud. |
| **INSERT** por cada incidente | Ver §3.3. |

```sql
-- V196 · 1) coordenadas propias de la novedad (el CCC puede no enviar foto)
alter table operator_operational_report
    add column latitude double precision,
    add column longitude double precision,
    add column accuracy_m double precision,
    add column location_source varchar(16),
    add column location_flag varchar(40);
alter table operator_operational_report add constraint ck_operator_report_location check (
    (latitude is null and longitude is null)
    or (latitude between -90 and 90 and longitude between -180 and 180));
alter table operator_operational_report add constraint ck_operator_report_location_source
    check (location_source is null or location_source in ('DEVICE','MAP'));
comment on column operator_operational_report.latitude is
    'Ubicación declarada al crear la novedad (SGI_CCC). Las del Operador la toman de su foto en evidence_object.';

-- V196 · 2) el CCC también crea novedades sin asignación ni empleado, y siempre con ubicación
alter table operator_operational_report drop constraint ck_operator_report_origin_context;
alter table operator_operational_report add constraint ck_operator_report_origin_context
    check (source in ('SGI_COMANDO','SGI_CCC') or (assignment_id is not null and employee_id is not null));
alter table operator_operational_report add constraint ck_operator_report_ccc_location
    check (source <> 'SGI_CCC' or (latitude is not null and longitude is not null));
```

### 3.2 Tabla nueva `client_incident_request`

Guarda la idempotencia y la traza del usuario del CCC. Va aparte para no meter columnas del CCC en la tabla de novedades.

```sql
-- V196 · 3) idempotencia y traza (SGI_CCC_SGI_COM_0013_v001)
create table client_incident_request (
    id uuid primary key,
    instance_country_id uuid not null,
    client_request_id uuid not null,
    report_id uuid not null references operator_operational_report(id),
    service_client_id varchar(120) not null,     -- client_id del token M2M
    user_subject varchar(120) not null,           -- X-User-Subject
    user_email varchar(254) not null,             -- X-User-Email
    user_role varchar(40) not null,               -- X-User-Role
    user_persona_id bigint,                       -- X-User-Persona-Id
    correlation_id varchar(80) not null,
    payload_hash varchar(64) not null,            -- sha256 del cuerpo normalizado (coordenadas incluidas)
    created_at timestamptz not null default now(),
    constraint uq_client_incident_request unique (instance_country_id, client_request_id)
);
create index ix_client_incident_request_subject
    on client_incident_request(instance_country_id, user_subject, created_at desc);
```

### 3.3 Fila de `operator_operational_report` (0013)

| Columna | Valor |
|---|---|
| `id` | UUID nuevo |
| `instance_country_id` | Instancia País (`ClientRequest.tenant()`) |
| `assignment_id`, `employee_id` | `null` |
| `username` | `X-User-Email` en minúsculas |
| `point_id`, `post_id` | Del cuerpo, ya validados |
| `report_type` | `INCIDENT` |
| `category`, `subcategory` | **Nombre** del catálogo, igual que la Consola (`selection.category().name()`) |
| `title`, `description`, `severity`, `occurred_at` | Del cuerpo |
| **`latitude`, `longitude`, `accuracy_m`, `location_source`** | De `location` |
| **`location_flag`** | `OUT_OF_RADIUS` o `null` (§1.1) |
| `status` | `CONFIRMED` (D1) |
| `source` | `SGI_CCC` (D2) |
| `routing_target`, `routing_status` | `STC`, `PENDING_INTEGRATION` |
| `photo_count` | `0` o `1`, lo que declaró el CCC |
| `payload_hash` | El mismo de `client_incident_request` |
| `reporter_persona_id` | `X-User-Persona-Id`, o `null` para `PRESIDENCIA` y `DIRECTOR_NACIONAL` sin persona |
| `created_at`, `updated_at` | `now()` |

La novedad y `client_incident_request` se insertan en la **misma transacción**.

### 3.4 Fila de `evidence_object` (0014, solo si hay foto)

V196 amplía `ck_evidence_object_context` de V175. Para una foto de novedad sin asignación ni empleado, `client_incident_report_id` identifica la solicitud del CCC mediante clave foránea y debe coincidir con `event_id` y `target_id`. Un índice único limita esa solicitud a una foto.

| Columna | Valor |
|---|---|
| `id` | UUID nuevo |
| `client_evidence_id` | Del `metadata` (es la llave de idempotencia, `UNIQUE` por instancia) |
| `client_incident_report_id` | Identificador del reporte enlazado a la solicitud del CCC. |
| `upload_batch_id` | `client_evidence_id`, porque es una sola foto |
| `event_id`, `target_id` | `reportId`, igual que el Operador |
| `target_type` | `OPERATIONAL_REPORT` |
| `assignment_id`, `employee_id`, `incident_id` | `null` |
| `username` | `X-User-Email` en minúsculas |
| `bucket`, `object_key` | Los asigna el almacenamiento de Comando, con el mismo servicio que usa `OperatorEvidenceResource` |
| `content_type`, `size_bytes`, `sha256`, `captured_at` | Del archivo y del `metadata` |
| `latitude`, `longitude`, `accuracy_m` | Las de la foto; si no vienen, las de la novedad |
| `source` | `GALLERY`. El `CHECK` solo admite `CAMERA` o `GALLERY`, y una foto subida desde el navegador es de galería. Si se quiere distinguir, se amplía el `CHECK` en V196 con `CCC_UPLOAD`. |
| `flags` | `GALLERY`, más `SUSPECTED_REUSE` si el sha256 ya existe en otro evento (misma regla que `OperatorEvidenceResource.flags`) |
| `status` | `STORED` |
| `received_at` | `now()` |

### 3.5 Tablas que solo se leen

`point`, `service`, `company`, `post`, `post_operational_config` (coordenadas de los puestos, para el centroide y el radio), `operational_setting` (radio), `incident_category_catalog`, `incident_subcategory_catalog`, `incident_type_catalog`, `incident_severity_catalog`, `user_operational_scope`, `company_region` e `instance_country_context`.

### 3.6 Tablas que se llenan solas

| Tabla | Por qué |
|---|---|
| `client_api_access` | `ClientApiGuard` registra cada llamada de `0012`–`0015`. No tiene `CHECK` sobre `interface_id`. |
| `operator_operational_report_decision` | **No** se toca al crear. La llenan después la Consola (`APPROVE`, `DISCARD`) y STC (`FINALIZE`). |

---

## 4. Interconexión en CORE

### 4.1 Catálogo de Comando (va en el delta SITC)

Agrega cuatro entradas a `backend/src/main/resources/interconnections/sgi-comando-catalog.json` y a `docs/interconnections/SGI_COM_INTERCONNECTION_CATALOG.json`, con la misma forma que la de `SGI_CCC_SGI_COM_0011`:

| Ref | Método / ruta | `contentType` | Criticidad |
|---|---|---|---|
| `SGI_CCC_SGI_COM_0012` | `GET /api/v1/client/incidents/catalog` | `application/json` | `MEDIUM` |
| `SGI_CCC_SGI_COM_0013` | `POST /api/v1/client/incidents` | `application/json` | `HIGH` |
| `SGI_CCC_SGI_COM_0014` | `POST /api/v1/client/incidents/{reportId}/photo` | `multipart/form-data` | `MEDIUM` |
| `SGI_CCC_SGI_COM_0015` | `GET /api/v1/client/incidents/requests` | `application/json` | `MEDIUM` |

Las cuatro llevan `sourceProgramId: SGI_CCC`, `targetProgramId: SGI_COM`, `dataOwnerProgramId: SGI_COM`, `REST_API`, `SYNC`, `HTTPS` y `v1`. En `notes` van la autenticación, los encabezados obligatorios, `Idempotency-Key` (0013) o `clientEvidenceId` (0014) y la auditoría en `client_api_access`.

### 4.2 Registro y binding en CORE (lo hace CORE)

1. Importa el delta SITC como ESCENARIO (igual que con `CR-SGI_COM-0001`).
2. Registra `SGI_CCC_SGI_COM_0012_v001` a `0015_v001`.
3. Define el binding de cada una por **Instancia PE y ambiente** (`DEVELOPMENT`, `UAT`, `PRODUCCION`):
   - `HOST`, `PORT` y `BASE_PATH` de Comando: los mismos de `0001`–`0011`;
   - `AUTH_TYPE = OAUTH2_CLIENT_CREDENTIALS`;
   - `CREDENTIAL_REF` del CCC: el mismo de IF01–IF11, o el nuevo del paso 2.3.
4. Deja los bindings de `0013` y `0014` **desactivados** en producción hasta terminar la UAT.

### 4.3 Proxy y red

- `/api/v1/client/` ya es alcanzable desde el backend del CCC. Comprueba que el proxy no rechace `POST` en esa ruta.
- **Tamaño de cuerpo:** la foto pesa hasta 5 MB.
  - En el proxy de Comando, sube `client_max_body_size` a **6m** al menos para `/api/v1/client/incidents/`.
  - En el CCC (nginx con 1 MB por defecto), lo mismo para su ruta de subida.
  - En Quarkus, revisa `quarkus.http.limits.max-body-size` (≥ 6M).

---

## 5. Instructivo paso a paso (Comando)

### Paso 1. Rama y constantes

1. Crea una rama desde `sgiComandoDev`, por ejemplo `feature/ccc-incidentes`.
2. En `interconnections/InterconnectionIds.java`, debajo de `CCC_POINT_CHAT_SEND`:

```java
public static final String CCC_INCIDENT_CATALOG  = "SGI_CCC_SGI_COM_0012_v001";
public static final String CCC_INCIDENT_CREATE   = "SGI_CCC_SGI_COM_0013_v001";
public static final String CCC_INCIDENT_PHOTO    = "SGI_CCC_SGI_COM_0014_v001";
public static final String CCC_INCIDENT_REQUESTS = "SGI_CCC_SGI_COM_0015_v001";
```

### Paso 2. Migración V196

Crea `backend/src/main/resources/db/migration/V203__client_incident_requests.sql` con los tres bloques de §3.1 y §3.2. **No** edites V135 ni `flyway_schema_history`.

### Paso 3. Configuración

En `application.properties`, en el bloque `sgi.client-api.*`:

```properties
# Creación de incidentes desde el CCC (SGI_CCC_SGI_COM_0012 a 0015). false = 503 solo en esas cuatro.
sgi.client-api.incidents.enabled=${SGI_CLIENT_API_INCIDENTS_ENABLED:true}
sgi.client-api.incidents.roles=${SGI_CLIENT_API_INCIDENTS_ROLES:PRESIDENCIA,DIRECTOR_NACIONAL,DIRECTOR_ZONA,COORDINADOR_COMPANIA,ASISTENTE_OPERACIONES}
sgi.client-api.incidents.max-age-days=${SGI_CLIENT_API_INCIDENTS_MAX_AGE_DAYS:7}
sgi.client-api.incidents.photo-max-bytes=${SGI_CLIENT_API_INCIDENTS_PHOTO_MAX_BYTES:5242880}
```

Agrega `SGI_CLIENT_API_INCIDENTS_ENABLED` a `docker-compose.servidor.yml`, junto a `SGI_CLIENT_API_ENABLED`.

### Paso 4. Recurso REST

Crea `clientapi/ClientIncidentResource.java`. Usa **`@Path("/api/v1/client")`** a nivel de clase, igual que `ClientPointChatResource`: Quarkus elige la clase por el prefijo más largo, y un prefijo más específico taparía las rutas existentes.

```java
@Path("/api/v1/client") @PermitAll @Produces(MediaType.APPLICATION_JSON)
public class ClientIncidentResource {
    @Inject ClientApiGuard guard;
    @Inject ClientIncidentActions actions;
    @Context HttpHeaders headers;

    @GET @Path("/incidents/catalog")
    public Response catalog() {
        return guard.run(InterconnectionIds.CCC_INCIDENT_CATALOG, headers, null, null, actions::catalog);
    }

    @POST @Path("/incidents") @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@HeaderParam("Idempotency-Key") String key, ClientIncidentDto.Create body) {
        return guard.run(InterconnectionIds.CCC_INCIDENT_CREATE, headers,
                body == null || body.pointId() == null ? null : body.pointId().toString(),
                body == null || body.clientRequestId() == null ? null : body.clientRequestId().toString(),
                r -> actions.create(r, key, body));
    }

    @POST @Path("/incidents/{reportId}/photo") @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response photo(@PathParam("reportId") UUID reportId,
                          @RestForm("metadata") String metadata, @RestForm("file") FileUpload file) {
        return guard.run(InterconnectionIds.CCC_INCIDENT_PHOTO, headers, null, reportId.toString(),
                r -> actions.photo(r, reportId, metadata, file));
    }

    @GET @Path("/incidents/requests")
    public Response mine(@QueryParam("page") Integer page, @QueryParam("size") Integer size) { /* 0015 */ }

    @GET @Path("/incidents/requests/{clientRequestId}")
    public Response one(@PathParam("clientRequestId") UUID id) { /* 0015, 404 si no es del subject */ }
}
```

### Paso 5. Lógica de creación (`ClientIncidentActions.create`, `@Transactional`)

En este orden:

1. Si `incidents.enabled` es `false`, lanza `ClientApiException.unavailable(...)`.
2. Si el rol no está en `incidents.roles`, responde `403 ROLE_NOT_ENABLED`.
3. Si `r.email()` es `null`, responde `400 INVALID_PARAMETER` (`X-User-Email`).
4. Valida el cuerpo (§1.1), **coordenadas incluidas**, y que `Idempotency-Key` sea igual a `clientRequestId`.
5. Calcula `payloadHash` como el sha256 de los campos normalizados, con las coordenadas redondeadas a 6 decimales (igual que `OperatorReportResource.hash`).
6. Busca `client_incident_request` por `(tenant, clientRequestId)` con `for update`:
   - si existe con el mismo hash, devuelve un `200` con la respuesta guardada;
   - si existe con otro hash, responde `409 IDEMPOTENCY_CONFLICT`.
7. Resuelve el punto en el alcance con `ClientPointQueries.points(r, null, pointId, Paging(0,1))`. Si no está, `404`. Si viene `postId`, comprueba que sea de ese punto.
8. Calcula `location_flag`:
   - toma el centro `point.location` que ya devuelve IF02 (`POSTS_CENTROID`);
   - toma el radio de `operational_setting`, o 50 m;
   - mide la distancia con `GeoDistance.meters` (ya existe);
   - si el punto no tiene coordenadas (`source = NONE`), deja el flag en `null`.
9. Canoniza el catálogo con `IncidentCatalogService`. Si hace falta, extrae un método que reciba los IDs: hoy recibe el `ObjectNode` de la Consola.
10. Inserta en `operator_operational_report` (§3.3) y en `client_incident_request`.
11. Si la Consola tiene aviso en vivo de novedades nuevas, dispáralo. Revisa `NotificationResource` y `socket/`.
12. Devuelve `201` con `ClientApiGuard.common(...)`. Si `photoCount = 1`, `photoStatus` sale `MISSING` hasta que llegue la foto.

### Paso 6. Lógica de la foto (`ClientIncidentActions.photo`, `@Transactional`)

1. Haz los mismos pasos 1–3 de la creación.
2. Busca `client_incident_request` por `report_id` con el mismo `user_subject`. Si no, `404`. Bloquea la novedad con `for update` y exige `status = CONFIRMED` y `photo_count = 1`.
3. Valida el `metadata` y el archivo (tipo, tamaño, sha256 recalculado con `Digests.sha256Hex`).
4. Idempotencia por `EvidenceObject.byClientId(tenant, clientEvidenceId)`: el mismo sha256 responde `200 ALREADY_STORED`; otro, `409`. Si ya existe otra foto de esa novedad: `409 PHOTO_LIMIT`.
5. Guarda el archivo con el mismo servicio de almacenamiento y la misma convención de `object_key` que `OperatorEvidenceResource`. **Copia esa lógica a un método común**, no la dupliques.
6. Inserta `evidence_object` (§3.4) y llama a `evidenceUrls.assign(e)` igual que el Operador.
7. Devuelve `201`.

### Paso 7. Que el resto de Comando lea las coordenadas y reconozca `SGI_CCC`

| Archivo | Cambio |
|---|---|
| `operator/OperatorReportResource.java` (`SELECT`, ~línea 175) | Hoy las coordenadas salen solo de la foto (`ev.latitude`…). Cámbialo a `coalesce(r.latitude, ev.latitude)`, `coalesce(r.longitude, ev.longitude)` y `coalesce(r.accuracy_m, ev.accuracy_m)`. Así, una novedad del CCC sin foto también muestra su ubicación. Corrige también el comentario «Las coordenadas no viven en el reporte». |
| Consola · Novedades (frontend: detalle y mapa) | Usa las coordenadas que ya vienen en el detalle. Muestra el aviso `OUT_OF_RADIUS`, el origen "Cliente (CCC)" y el correo (`username`). Revisa que los filtros por origen acepten `SGI_CCC`. |
| `clientapi/ClientReportQueries.java:101` | Hoy todo lo que no es `SGI_COMANDO` sale como `SGI_OPERADOR_LOCAL` / "Agente de seguridad". Agrega `SGI_CCC` → "SGI: Client Command Center". Si el contrato de IF01 tiene campo de ubicación, llénalo con las columnas nuevas. |
| `reporting/ReportingSource.java:190,199` | `case when r.source='SGI_COMANDO' then 'CONFIRMED'` → `r.source in ('SGI_COMANDO','SGI_CCC')`. |
| `smc/SmcDepartmentPublisher.java:108` | Excluye también `SGI_CCC` (`source not in ('SGI_COMANDO','SGI_CCC')`). Un incidente del cliente no es un hecho de un agente. Confírmalo con SMC. |
| `operation/OperationalEvidenceResource.java` | Ya muestra la foto `OPERATIONAL_REPORT` y el aviso `MISSING`. Comprueba que funcione con `employee_id` nulo, porque `ownPhotos` podría filtrar por agente. |
| `clientapi/ClientEvidenceQueries.java` | IF08 ya entrega fotos de novedades `APPROVED` o `FINALIZED`. Comprueba que incluya las del CCC. |
| `operation/IncidentNotificationResource.ensureOperationalReport` | Si el `source` no es `SGI_COMANDO`, no actualiza la novedad (correcto para `SGI_CCC`). Comprueba que se pueda abrir un expediente `INC-…` ligado desde una novedad del CCC. |

### Paso 8. Contrato y documentación

1. `docs/interconnections/SGI_CCC_SGI_COM_0001_v001.openapi.yaml`: agrega las cuatro rutas, los esquemas `IncidentCreate` (con `Location`), `IncidentCreated`, `IncidentPhotoMetadata`, `IncidentPhotoStored`, `IncidentCatalog` e `IncidentRequest`, y los errores `IDEMPOTENCY_CONFLICT`, `REPORT_CLOSED`, `PHOTO_LIMIT`, `CHECKSUM_MISMATCH`, `413` y `415`. Coordínalo con el CCC: el contrato es copia del suyo.
2. Las dos copias del catálogo JSON (§4.1).
3. `docs/CLIENT_API_V1.md`: filas en §1, los errores nuevos en §3, las variables nuevas en §6 y los grupos nuevos en §7.
4. `docs/INTERCONNECTIONS.md`: las cuatro filas nuevas y el total.
5. Paquete SITC: regenera el delta en `sitc/` siguiendo `docs/SITCPACK.md`.

### Paso 9. Pruebas (`ClientIncidentHttpTest`, con `ClientApiHttpTest` como modelo)

**Seguridad y encabezados**

- Token sin el grupo `SGI_CCC_SGI_COM_0013` → `401`.
- `X-Interconnection-Id` de otro servicio → `400 UNKNOWN_INTERCONNECTION`.
- Rol `CLIENTE` → `403`.
- Sin `X-User-Email` → `400`.

**Creación**

- Falta `Idempotency-Key`, o no coincide con `clientRequestId` → `400`.
- Sin `location`, con latitud 95, o con `0,0` → `400` y `fields` = `location.latitude`.
- Punto fuera del alcance de un `COORDINADOR_COMPANIA` → `404`.
- Puesto de otro punto, o subcategoría de otra categoría → `400`.
- Creación sin foto (`photoCount = 0`) → `201`. La fila queda `SGI_CCC`/`CONFIRMED` **con latitud y longitud** y `photo_count = 0`. Hay una fila en `client_incident_request`.
- Coordenadas a 2 km del punto → `201` con `location.flag = OUT_OF_RADIUS`.
- Reintento con la misma llave y el mismo cuerpo → `200` y no hay una segunda fila. Misma llave con otras coordenadas → `409`.

**Foto**

- Creación con `photoCount = 1` → `photoStatus = MISSING`.
- Subida de la foto → `201`. `evidence_object` queda con `target_type = OPERATIONAL_REPORT`, sin asignación ni empleado, y la Consola deja de mostrar `MISSING`.
- Mismo `clientEvidenceId` y mismo archivo → `200 ALREADY_STORED`. Otro archivo con el mismo id → `409`. Una segunda foto distinta → `409 PHOTO_LIMIT`.
- sha256 que no coincide → `400`. PDF → `415`. 6 MB → `413`.
- Foto para una novedad de otro usuario → `404`. Para una ya aprobada → `409 REPORT_CLOSED`.

**Lectura y regresión**

- El detalle de Consola · Novedades muestra las coordenadas de una novedad del CCC **sin foto**. Las novedades del Operador siguen mostrando las de su foto.
- La novedad **no** sale en IF01 hasta que la aprueben. Después de `APPROVE` sí sale, y su foto se obtiene con IF08.
- `0015` solo devuelve lo del mismo `X-User-Subject`, con coordenadas y URL firmada de la foto.
- `SGI_CLIENT_API_INCIDENTS_ENABLED=false` → `503` en `0012`–`0015`, mientras IF01–IF11 siguen respondiendo.
- Las pruebas existentes (`ClientApiHttpTest`, las de Novedades y las de evidencias del Operador) siguen pasando **sin modificarlas**.

Para correrlas, usa el mismo comando de `CLIENT_API_V1.md` §9 con `-Dtest=ClientIncidentHttpTest,ClientApiHttpTest`.

### Paso 10. Prueba integrada local

1. Levanta Comando con `docker-compose.ident-core-local.yml`.
2. En el IDENT y CORE falsos del CCC (`scripts/local/ident-core-local.mjs`), agrega los grupos `SGI_CCC_SGI_COM_0012` a `0015` al token M2M y los bindings `LOCAL` de las cuatro interconexiones.
3. Desde el CCC, crea un incidente **sin foto** y comprueba que llegue a Consola · Novedades como `CONFIRMED`, con origen CCC y ubicación en el mapa.
4. Crea otro **con foto**, súbela y comprueba que se vea en el detalle.
5. Aprueba los dos y comprueba que aparezcan en IF01 y en `0015` como `APPROVED`.

---

## 6. Trabajo en SGI_CCC (resumen para su equipo)

- `ComandoService`: agrega `IF12_INCIDENT_CATALOG`, `IF13_INCIDENT_CREATE`, `IF14_INCIDENT_PHOTO` e `IF15_INCIDENT_REQUESTS`.
- `ComandoGateway.callWrite(...)`, el mismo del plan de Comunicación: reintenta solo con llave (`Idempotency-Key` o `clientEvidenceId`), siempre la misma, y nunca en un 4xx. Mapea `409`, `400` con `fields`, `403`, `404`, `413` y `415`.
- **Foto:** pasa el multipart a Comando en streaming, sin guardarlo en disco. Valida tipo y tamaño antes de reenviar. Sube el límite de cuerpo de su nginx a 6 MB en esa ruta.
- **Coordenadas en el formulario:**
  - botón "Usar mi ubicación" (`navigator.geolocation`) → `source = DEVICE`, con `accuracyM`;
  - o elegir en el mapa del punto (ya lo tiene por IF02 e IF09) → `source = MAP`.
  - Sin coordenadas no se puede enviar.
- Envía `X-User-Email` desde el `Caller`. Genera `clientRequestId` y `clientEvidenceId` en el navegador al abrir el formulario, para que un doble clic no duplique.
- Flujo: `POST /incidents` → si hay foto, `POST /incidents/{id}/photo`. Si la foto falla, el incidente ya existe y queda en `MISSING`: el usuario puede reintentar la subida desde el seguimiento (`0015`).
- Decláralo en `META-INF/openapi.yaml` y `docs/API_CATALOG.md` del CCC (contract-first).

---

## 7. Vuelta atrás

1. **Inmediata:** `SGI_CLIENT_API_INCIDENTS_ENABLED=false` y reiniciar, o desactivar los bindings de `0013` y `0014` en CORE. La lectura (IF01–IF11) sigue funcionando.
2. **Datos:** los incidentes ya creados son novedades normales con `source = SGI_CCC`. La Consola puede descartarlos (`DISCARD`). No se borran a mano, tampoco sus fotos.
3. **Código:** V196 es aditiva y puede quedarse. Las columnas de ubicación son nullable y las novedades del Operador no las usan. Si hubiera que revertir algún `CHECK`, se hace con una migración nueva.

---

## 8. Verificación en Comando (2026-12-02)

Se compiló el backend con Java 25 y Flyway aplicó V196 en PostgreSQL 17 temporal. Las pruebas HTTP de IF12–IF15 usaron el verificador de IDENT de pruebas y almacenamiento compatible con S3 simulado. Se verificaron los reintentos simultáneos, el alcance por autor y punto, la ubicación sin foto en Consola, las fotos con checksum, la visibilidad en IF01/IF08 después de la aprobación y el interruptor independiente de incidentes. La prueba de visibilidad cambió el estado en la base de pruebas. La aprobación desde Consola y la entrega a STC quedan para UAT.

Pasaron 44 de 45 pruebas seleccionadas. La prueba de Operador `agentCanSeeStandardImages` recibió 404 para la imagen estándar de una patrulla. Se reprodujo el mismo resultado con el código anterior. El contrato OpenAPI, ambas copias de las cuatro entradas y las cinco operaciones del paquete `sitc/SGI_COM-CCC-INCIDENTES-COMPONENT_DELTA.sitcpack` se verificaron localmente.

## 9. Lista de verificación

| # | Quién | Tarea | Hecho |
|---|---|---|---|
| 1 | Producto | Cerrar D1–D8 (en especial: máximo de fotos y si las coordenadas lejos del punto solo avisan o rechazan) | ☐ |
| 2 | CORE | Confirmar que `0012`–`0015` están libres | ☐ |
| 3 | Comando | V196 (coordenadas, `CHECK`, tabla), recurso, creación, foto, lectura de coordenadas, ajustes de `source`, pruebas | Implementado y probado localmente |
| 4 | Comando | Contrato OpenAPI, dos catálogos JSON, `CLIENT_API_V1.md`, `INTERCONNECTIONS.md`, delta SITC | Preparados para revisión de CORE y CCC |
| 5 | IDENT | Agregar los grupos `SGI_CCC_SGI_COM_0012/13/14/15` a la credencial del CCC | ☐ |
| 6 | OpenBao | Solo si hay credencial nueva: secreto en KV y política del AppRole del CCC | ☐ |
| 7 | CORE | Importar el delta, registrar y hacer el binding por ambiente (`0013` y `0014` apagados en PROD) | ☐ |
| 8 | Infraestructura | Límite de cuerpo de 6 MB en los proxies de Comando y del CCC para la subida de la foto | Configurado en el proxy del repositorio de Comando. Verificar proxy externo y CCC |
| 9 | SGI_CCC | Gateway de escritura, formulario con ubicación y foto opcional, seguimiento | ☐ |
| 10 | QA | Prueba integrada local y UAT (crear con y sin foto → aprobar → aparece en IF01) | ☐ |
| 11 | Operaciones | Encender `0013` y `0014` en PROD | ☐ |
