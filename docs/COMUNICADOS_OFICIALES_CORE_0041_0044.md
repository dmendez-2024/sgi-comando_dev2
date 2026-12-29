# Comunicado oficial: lectura y constancia electrónica

## Alcance

SGI Comando permite enviar un comunicado oficial con un título y exactamente un PDF principal. Puede requerir confirmación de lectura, constancia electrónica o ambas. SGI Operador lo presenta en un modal al iniciar sesión o recuperar la sincronización. El modal no incluye un botón de Pánico.

La constancia **no es una firma criptográfica con certificado digital**. SGI Comando estampa en la esquina inferior derecha de la última página del PDF el nombre y la C.I. de la persona autenticada, junto con la fecha y hora. Si esa zona contiene información, añade una página limpia para no cubrir el contenido original. Conserva las páginas originales y sus dimensiones. La acción registra empleado, fecha y hora para auditoría. El PDF resultante se adjunta al chat.

### Posición de la firma

En «Configurar campos del documento», el campo «Firma» marca dónde debe firmar el colaborador (uno por documento; al guardarlo se activa «Firma Digital»). SGI Comando no escribe nada en ese lugar del PDF original: envía la posición a SGI Operador como `signaturePosition`:

```json
"signaturePosition": { "page": 0, "x": 0.30, "y": 0.85 }
```

- `page`: página, desde 0. `x`, `y`: **centro** de la firma como fracción (0 a 1) de la página tal como se ve, desde la esquina superior izquierda. Es la misma convención de `stamp` en la 0044.
- La constancia ocupa 65 × 15 mm alrededor de ese centro.
- `null`: no se configuró; el comportamiento es el anterior.
- Llega en el mensaje (socket `com.mensaje`, push, 0041 `messages` y 0042) y en cada objeto de `officialPending` (0041).
- Al firmar (`OFFICIAL_SIGN`), si hay posición configurada SGI Comando estampa ahí, aunque la app no envíe `stamp` o envíe otro.

## Interconexiones existentes que CORE debe actualizar

### `SGI_OPR_SGI_COM_0041` — `GET /api/v1/operator/communication/sync`

La respuesta conserva `cursor`, `hasMore`, `messages` y `conversations`. Añade `officialPending`, una lista de pendientes propios del empleado autenticado. Cada objeto contiene `messageId`, `scopeId`, `title`, `blocking`, `signatureRequired`, `documentId`, `sentAt`, `openedAt`, `confirmedAt`, `signedAt` y `signaturePosition`. CORE debe retransmitir la lista sin retirar campos. No debe cambiar el cursor ni convertir la lista en eventos paginados: se entrega en cada respuesta, incluso cuando `messages` esté vacío.

### `SGI_OPR_SGI_COM_0044` — `POST /api/v1/operator/communication/receipts`

Además de `DELIVERED` y `READ`, el contrato acepta los estados `OFFICIAL_OPEN`, `OFFICIAL_CONFIRM` y `OFFICIAL_SIGN` en cada item `{ "messageId": "UUID", "status": "..." }`. CORE debe pasar el cuerpo y la identidad autenticada del empleado a SGI Comando. La respuesta conserva `{ "applied": 1 }` para una acción exitosa. Un reintento del mismo estado no crea un segundo evento ni un segundo PDF.

El `messageId` es el de la fila de chat dirigida al empleado, no el identificador del envío masivo. SGI Comando comprueba titularidad por instancia-país y empleado. `OFFICIAL_CONFIRM` solo procede si el mensaje es bloqueante; `OFFICIAL_SIGN` solo si exige constancia y, cuando ambos están activos, después de confirmar lectura.

### `SGI_OPR_SGI_COM_0046` — PDF original y PDF con constancia

La descarga del PDF original mantiene `GET /api/v1/operator/communication/attachments/{attachmentId}/content`. El PDF con constancia queda adjunto al evento de chat, disponible por la misma ruta. CORE debe permitir el acceso del destinatario autenticado al adjunto de su evento.

## Pruebas de integración

1. Sin banderas: abrir el PDF, cerrar o pulsar «Entendido» y verificar `OFFICIAL_OPEN`.
2. Bloqueante: confirmar lectura; el chat registra una sola confirmación.
3. Constancia: pulsar «Firmar»; aparece un solo PDF con nombre y C.I. del usuario en el chat.
4. Ambas: confirmar lectura y después firmar en el mismo modal.
5. Repetir `OFFICIAL_CONFIRM` y `OFFICIAL_SIGN`; comprobar que no se duplican eventos ni adjuntos.
6. Enviar una acción con otro empleado o instancia-país; SGI Comando debe rechazarla.
