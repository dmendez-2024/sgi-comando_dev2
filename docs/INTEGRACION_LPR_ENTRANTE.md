# Lecturas de placas (LPR) → SGI Comando

Contrato `LPR_SGI_COM_0001_v001` v1 (interfaz `LPR_SGI_COM_0001_IF01`). Un proveedor externo envía cada lectura de placa a SGI Comando y Comando la guarda. Las imágenes van a MinIO y los datos a la tabla `lpr_reading` (migración `V245`). El payload es el del *Diccionario de datos LPR para Cajamarca*: 33 campos.

Estado: **demo en desarrollo**. Todavía no se muestra en Consola ni se asocia a un punto de Cajamarca.

| Dato | Valor |
|---|---|
| Origen → destino | Proveedor LPR → `SGI_COM` (dueño del dato: `SGI_COM`) |
| Servicio | `POST /api/v1/integrations/lpr/readings` |
| Desarrollo | `https://apps.cajamarca.ec/dev.comando/api/v1/integrations/lpr/readings` |
| Autenticación | Access token de IDENT para `SGI_COM`, de una persona con un rol de `sgi.lpr.roles` |
| Código | `backend/src/main/java/com/cajamarca/sgi/comando/lpr/` |

## 1. Obtener el token (IDENT)

El proveedor entra como un usuario de IDENT: correo, contraseña y un rol en el programa SGI_COM. Es el mismo flujo de la web de Comando: Authorization Code con PKCE y el cliente `sgi-com-web`.

1. `GET {IDENT}/oauth2/authorize?client_id=sgi-com-web&redirect_uri=<redirect>&response_type=code&state=x&code_challenge=<S256>&code_challenge_method=S256`. Responde `303` con `request=<uuid>` en `Location`.
2. `POST {IDENT}/api/v1/auth/login` con `{"request_id", "email", "password"}`. Responde `redirectTo` con `code`.
3. `POST {IDENT}/oauth2/token` (form) con `grant_type=authorization_code`, `code`, `client_id`, `redirect_uri` y `code_verifier`. Responde `access_token`.

El token dura **600 s**. El proveedor lo reutiliza en todos sus envíos y repite los 3 pasos poco antes de que venza, o cuando Comando responde `401`.

**Rol (temporal):** para el demo se acepta `CLIENTE` (`SGI_LPR_ROLES=CLIENTE`). Ese rol ya da acceso de lectura a otros servicios de Comando, como Bitácora, Consignas y Patrullas. Antes de producción, IDENT debe crear un rol exclusivo del proveedor y se cambia solo `SGI_LPR_ROLES`, sin tocar código (`SGI-LPR-DEC-002`).

## 2. Enviar una lectura

Cabeceras:

| Cabecera | Obligatoria | Valor |
|---|---|---|
| `Authorization` | Sí | `Bearer <access_token>` |
| `Content-Type` | Sí | `application/json` |
| `Idempotency-Key` | Sí | Igual al `id` de la lectura |
| `X-Correlation-Id` | No | 8 a 80 caracteres `[A-Za-z0-9._:-]`. Si falta, Comando genera uno y lo devuelve |
| `X-Interconnection-Id` | No | Si se envía, `LPR_SGI_COM_0001_v001` |
| `X-Contract-Version` | No | Si se envía, `v1` |

Cuerpo: **una lectura por envío**, con los campos del diccionario.

**Obligatorios:** `id`, `license_plate`, `detected`, `camera_id`, `confidences`, `frame_resolution`, `bbox_car`, `bbox_plate`, `image_base64` y `plate_base64`. Los demás son opcionales, pero si llegan deben tener el tipo correcto.

| Campo | Regla |
|---|---|
| `id` | De 8 a 40 caracteres: letras, dígitos, `-` o `_`. El ejemplo del diccionario trae un guion, aunque el texto dice "alfanumérico" |
| `license_plate` | Mayúsculas y dígitos, sin guiones ni espacios, hasta 16. Las minúsculas se convierten a mayúsculas |
| `detected`, `created`, `updated`, `time_detection` | ISO 8601 **con zona** (`Z` o `+00:00`) |
| `detected` | Como máximo 5 minutos en el futuro y no más antigua que 168 h (7 días, para reenviar lo acumulado tras una caída) |
| `camera_id`, `camera_group_id`, `client_id`, `client_external_id`, `event_type` | Enteros (no texto) |
| `direction` | Entero, o `""` si la cámara no tiene sentido configurado |
| `confidences` | Número de 0 a 1 |
| `frame_resolution` | `{width, height}`, enteros positivos |
| `bbox_car`, `bbox_plate`, `bbox_list.*` | `{points: [[x, y], [ancho, alto]]}`, con ancho y alto positivos. `bbox_car` puede salirse del cuadro |
| `occlusion` | `true` o `false` |
| `occlusion_plate` | `0` o `1` |
| `count_oclusion` | Entero ≥ 0. Se escribe así, como en el diccionario |
| `image_base64`, `plate_base64` | JPEG en base64 estándar (RFC 4648), sin prefijo `data:` ni saltos de línea. Máximo 3 MB el cuadro y 512 KB la placa, ya decodificados |

Ejemplo de respuesta `201`:

```json
{"id":"8f6c…","readingId":"Qm4xT9IBrumSF-63aZ01","status":"STORED","receivedAt":"2026-12-17T15:04:05.123Z","correlationId":"lpr-…"}
```

## 3. Respuestas

| HTTP | `code` / `status` | Qué hacer |
|---|---|---|
| 201 | `STORED` | Lectura guardada |
| 200 | `DUPLICATE` | Ya estaba guardada con el mismo contenido. No es un error |
| 400 | `INVALID_PAYLOAD` / `INVALID_HEADER` | Corregir los campos de `fields`. No reintentar igual |
| 401 | `INVALID_TOKEN` | Token faltante, inválido o vencido: pedir otro a IDENT |
| 403 | `ROLE_NOT_ALLOWED` / `TOKEN_NOT_ALLOWED` / `INSTANCE_COUNTRY_MISMATCH` | Usuario sin el rol, token de otro programa o de otra Instancia PE |
| 409 | `READING_ID_CONFLICT` | El `id` ya existe con otros datos. Una lectura no se modifica |
| 413 | `PAYLOAD_TOO_LARGE` | Imagen más grande que el límite |
| 429 | `RATE_LIMITED` | Esperar los segundos de `Retry-After`. Por defecto, 600 envíos por minuto por remitente |
| 503 | `UNAVAILABLE` | Servicio apagado o MinIO no disponible: reintentar con el **mismo** `id` después de `Retry-After` |
| 500 | `INTERNAL_ERROR` | Reintentar con el mismo `id`. Si se repite, avisar con el `correlationId` |

Los errores responden `{code, message, correlationId, fields: [{field, message}]}`. Toda respuesta lleva `X-Correlation-Id`, `X-Contract-Version: v1` y `Cache-Control: no-store`. El log de Comando marca cada envío con `[SGI-LPR]`.

**Reintentos:** una lectura se identifica por remitente e `id`. Reenviar el mismo `id` con el mismo contenido nunca la duplica, así que el proveedor puede reintentar con seguridad ante `5xx`, timeouts o caídas de red.

## 4. Lo que no se debe enviar

Datos personales (nombres, cédulas, teléfonos), contraseñas o accesos a equipos y cámaras, ni otros adjuntos fuera de las dos imágenes del contrato.

## 5. Seguridad y operación

- Solo HTTPS. La lista de IP de origen permitidas se aplica en el proxy o el firewall (Seguridad Lógica), no en la aplicación: el backend recibe las peticiones a través de nginx.
- El proxy debe admitir cuerpos de al menos 6 MB en esta ruta (3 MB de cuadro más la placa, en base64).
- La firma HMAC de cada envío queda para una fase posterior.
- La placa vehicular puede considerarse dato personal: falta definir cuánto tiempo se guardan las imágenes (bucket `sgi-lpr`). Hoy no se borran.

## 6. Configuración (variables de entorno)

`application.properties` solo declara `sgi.lpr.enabled` y `sgi.lpr.roles`. Las demás tienen su valor por defecto en el código, y cada una se cambia por ambiente con su variable de entorno sin tocar el archivo.

| Variable | Por defecto | Uso |
|---|---|---|
| `SGI_LPR_ENABLED` | `true` | `false` responde 503 a todos los envíos |
| `SGI_LPR_ROLES` | `CLIENTE` | Roles de IDENT que pueden enviar, separados por coma |
| `SGI_LPR_BUCKET` | `sgi-lpr` | Bucket de MinIO de las imágenes |
| `SGI_LPR_RATE_LIMIT_PER_MINUTE` | `600` | Envíos por minuto por remitente (0 = sin límite) |
| `SGI_LPR_MAX_AGE_HOURS` / `SGI_LPR_FUTURE_SKEW_SECONDS` | `168` / `300` | Ventana aceptada para `detected` |
| `SGI_LPR_MAX_IMAGE_BYTES` / `SGI_LPR_MAX_PLATE_IMAGE_BYTES` | `3145728` / `524288` | Tamaño máximo de cada imagen |

## 7. Consulta de las lecturas (uso interno de Comando)

Solo **Presidente, Monitor y Director Nacional** (`PRESIDENTE`, `MONITOR`, `DIRECTOR_NACIONAL`), con su token de IDENT de SGI_COM. El rol del proveedor (`sgi.lpr.roles`) envía lecturas pero no las consulta (403). Solo devuelve lecturas de la Instancia PE de este SGI Comando.

`GET /api/v1/lpr/readings`

| Parámetro | Por defecto | Regla |
|---|---|---|
| `from` / `to` | últimas 24 h | ISO 8601 con zona, sobre `detected`. `from` < `to`; rango máximo 31 días |
| `plate` | — | Placa exacta; se pasa a mayúsculas. Solo letras y dígitos |
| `cameraId` | — | `camera_id` del proveedor |
| `page` / `size` | `0` / `50` | `size` de 1 a 200 |

Respuesta 200 (`Cache-Control: no-store`), la más reciente primero:

```json
{
  "items": [{
    "id": "8f0c…", "readingId": "LPRDOC2026A1B2C3", "licensePlate": "PCX4821",
    "detectedAt": "2026-12-17T15:04:05Z", "receivedAt": "2026-12-17T15:04:06Z",
    "camera": {"id": 212, "label": "Garita Norte", "externalId": "…", "groupId": 7, "groupExternalId": "…"},
    "vehicle": {"vehicleType": "car", "carType": "suv", "color": "gray", "brand": "toyota", "model": "rav4"},
    "direction": 3, "directionLabel": "in", "confidence": 0.94,
    "frameResolution": {"width": 1920, "height": 1080}, "bboxCar": {…}, "bboxPlate": {…}, "bboxList": {…},
    "sentBy": "correo del usuario que envió",
    "imageUrl": "https://apps.cajamarca.ec/dev.comando/api/v1/lpr/readings/8f0c…/image",
    "plateImageUrl": "https://apps.cajamarca.ec/dev.comando/api/v1/lpr/readings/8f0c…/plate-image"
  }],
  "page": 0, "size": 50, "total": 1, "from": "…", "to": "…"
}
```

- `imageUrl` y `plateImageUrl` devuelven el JPEG (cuadro completo y recorte de la placa). Piden el **mismo token** y los mismos roles: no son URL públicas ni firmadas. La base sale de `sgi.evidence.public-base-url` (en dev `https://apps.cajamarca.ec/dev.comando`).
- El bucket y la clave de MinIO no salen en la respuesta.
- Errores: 400 `INVALID_PARAMETER` con `fields`; 401 sin token; 403 rol no permitido; 404 lectura o imagen inexistente; 503 si MinIO no responde.

## 8. Pendiente

- Rol exclusivo del proveedor en IDENT, en lugar de `CLIENTE`, y a futuro un cliente de sistema (`client_credentials`).
- Registrar `LPR_SGI_COM_0001_v001` en CORE con el nombre definitivo del proveedor.
- Asociar `camera_external_id` a un punto o componente de Seguridad Electrónica (`point_id` y `component_id`, hoy vacíos).
- Definir qué lecturas son alarmas (por ejemplo, según `event_type` o listas de placas) y mostrarlas en Consola.
- Retención de imágenes.
