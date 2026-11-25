# Lectura de QR de Lista Blanca

El lector de SGI Operador envía el contenido escaneado a `POST /api/v1/operator/access-control/qr/resolve` (interconexión CORE `0035`). SGI COMANDO acepta dos formatos:

| Contenido leído | Resolución |
| --- | --- |
| 32 caracteres hexadecimales | Comparar con `MD5(identificación)` de la persona registrada. Compatibilidad con la plataforma anterior. |
| `SGI-WL1.<token>` | Calcular SHA-256 de los 32 bytes del token y buscar su huella almacenada. Es el QR emitido actualmente por SGI COMANDO. |

Después de resolver la identidad, ambos formatos pasan por las mismas comprobaciones: credencial no revocada, autorización de Lista Blanca vigente para el cliente y punto de la asignación, y ausencia de restricción activa en Lista Negra. La respuesta autorizada contiene identificación, apellidos, nombres, acreditación, referencia organizacional y fotografía si existe.

Los registros y QR existentes no se reescriben. Los QR nuevos siguen usando `SGI-WL1` con token aleatorio; el MD5 solo se acepta en lectura. La migración `V126` preservó la imagen y la huella del QR al unificar la identidad de la persona.
