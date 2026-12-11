# Avisos push de Pánico y Coacción para Monitoreo

La campana de SGI Comando sigue siendo la bandeja de alarmas. Web Push agrega un aviso genérico del sistema cuando Chrome suspende la pestaña. El aviso no contiene nombres, clientes, puestos ni identificadores. Al abrirlo, el monitor vuelve a SGI Comando y consulta la bandeja autenticada.

## Activación por ambiente

1. Generar un par VAPID P-256 con Java 25: `java backend/scripts/GenerateVapidKeys.java`. Guardar la clave privada únicamente en el administrador de secretos del despliegue. Usar pares separados para desarrollo y producción.
2. Configurar `SGI_MONITOR_PUSH_VAPID_PUBLIC_KEY`, `SGI_MONITOR_PUSH_VAPID_PRIVATE_KEY_PKCS8` y `SGI_MONITOR_PUSH_VAPID_SUBJECT` (por ejemplo, `mailto:monitoreo@cajamarca.ec`) en SGI Comando. Sin estas tres variables, el canal push queda deshabilitado y la campana existente sigue funcionando.
3. Verificar salida HTTPS del servidor hacia el proveedor push del navegador (FCM para Chrome; servicios Mozilla o Windows según navegador). Revisar la gobernanza de esta conexión externa en CORE antes de habilitarla en producción.
4. Publicar backend, migración V234 y frontend juntos. El service worker se sirve desde la base propia de cada ambiente: `/dev.comando/alarm-push-sw.js` o `/comando/alarm-push-sw.js`.
5. Después del ingreso, la primera interacción del Monitor puede abrir el permiso nativo de notificaciones del navegador. No hay un botón adicional en SGI Comando. El navegador conserva la suscripción y la aplicación la renueva al iniciar sesión.

## Reglas

- Solo se registra una persona autenticada con rol `MONITOR` e identidad `persona_id` de IDENT.
- Al crear Pánico o Coacción, se preparan entregas solo para estaciones registradas de monitores con una asignación publicada de Monitoreo vigente.
- El trabajador envía el push solo si la alarma sigue `NEW`. Si otro monitor la reconoce antes del envío, se cancela. Una entrega ya aceptada por el proveedor push puede llegar con un breve retraso; la bandeja siempre muestra el estado actualizado.
- La entrega se guarda para reintentos y se deduplica por alarma y estación. Las suscripciones vencen después de 30 días y se renuevan con la sesión activa.
- El push puede mostrar una notificación del sistema con la pestaña suspendida. **No garantiza que se reproduzca automáticamente el MP3**: esa capacidad sigue sujeta al navegador y al sistema operativo.

## Verificación

Probar con dos estaciones y dos monitores de turno. Conceder permiso en ambas, minimizar el navegador, generar una alarma nueva y comprobar que ambos reciben la notificación del sistema. Reconocer la alarma antes de una entrega de prueba y verificar que la entrega pendiente se cancela. Repetir con Código de Coacción, con un monitor fuera de turno, con permiso denegado y después de reiniciar el backend.
