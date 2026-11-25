# Lectura de QR de Lista Blanca

El lector de SGI Operador envía el contenido escaneado a `POST /api/v1/operator/access-control/qr/resolve` (interconexión CORE `0035`). SGI COMANDO acepta dos formatos:

| Contenido leído | Resolución |
| --- | --- |
| 32 caracteres hexadecimales | Comparar con `MD5(identificación)` de la persona registrada. Compatibilidad con la plataforma anterior. |
| `SGI-WL1.<token>` | Calcular SHA-256 de los 32 bytes del token y buscar su huella almacenada. Es el QR emitido actualmente por SGI COMANDO. |

Después de resolver la identidad, ambos formatos pasan por las mismas comprobaciones: credencial no revocada, autorización de Lista Blanca vigente para el cliente y punto de la asignación, y ausencia de restricción activa en Lista Negra. La respuesta autorizada contiene identificación, apellidos, nombres, acreditación, referencia organizacional y fotografía si existe.

Los registros y QR existentes no se reescriben. Los QR nuevos siguen usando `SGI-WL1` con token aleatorio; el MD5 solo se acepta en lectura. La migración `V126` preservó la imagen y la huella del QR al unificar la identidad de la persona.

## Localización de un ingreso abierto para Egreso

El mismo `POST /api/v1/operator/access-control/qr/resolve` acepta `purpose: "EXIT"`, además de `assignmentId`, `pointId` y `qrValue`. En este caso responde `decision: "FOUND"` y `records` con los ingresos abiertos del punto que coinciden con el QR; cada registro incluye `recordId`, `recordVersion`, identificación, nombres, acreditación, protocolo y fecha de ingreso. Si no hay coincidencias, responde `decision: "NOT_FOUND"` y una lista vacía.

La búsqueda exige una asignación vigente en el punto y una acreditación de un protocolo PAX de Egreso o Ambos activo en el puesto, con un campo de captura QR que corresponda a la acreditación del ingreso. No limita la consulta a 48 horas ni exige que la autorización de Lista Blanca siga vigente: una persona que ya ingresó debe poder salir. Esta operación solo localiza el registro; la salida se registra mediante el flujo de egreso existente y su propia validación. Si se omite `purpose`, se conserva la validación de QR para ingreso descrita arriba. La interconexión CORE `0035` mantiene la misma ruta y agrega este propósito y su respuesta.
