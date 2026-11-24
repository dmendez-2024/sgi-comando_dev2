# Alarma electrónica de Pánico — SGI Operador → SGI Comando

El gesto PAN-001 (una pulsación y una segunda sostenida 3 segundos) crea un evento local con `panicEventId` estable. La cola de SGI Operador lo envía a través de CORE y lo reintenta con el mismo identificador. La pantalla móvil dice «pendiente de confirmación» hasta que Comando responde; nunca declara entregada una alerta solamente por guardarla en el teléfono.

## Contrato a registrar en CORE

- ID propuesto: `SGI_OPR_SGI_COM_0047_v001`, interfaz `SGI_OPR_SGI_COM_0047_IF01`.
- `POST /api/v1/operator/panics`; Bearer de IDENT; `Idempotency-Key = panicEventId`.
- JSON: `{"panicEventId":"uuid","assignmentId":"uuid","triggeredAt":"2026-11-23T16:00:00Z"}`.
- Comando deriva agente, compañía, cliente, punto y puesto de la identidad y asignación. La app no puede declararlos libremente.
- Respuesta: evento persistido con `id`, ubicación, agente y estado `NEW`. Un reintento con el mismo ID y contenido devuelve el mismo evento.

## Consola

La alarma aparece en **Alarmas electrónicas**, subtipo **Pánico**, prioridad crítica. También figura en Todos, Atención requerida y Críticas. El monitorista la reconoce y luego la resuelve con una nota obligatoria. Quedan autor y hora de ambas acciones. La campana muestra las alarmas activas según alcance de compañía.

Comando guarda la alarma antes de presentarla. La Consola y la campana consultan el servidor cada 15 segundos mientras la pantalla está abierta. Esto permite recuperar alarmas tras una desconexión o recarga, sin depender de la entrega del socket.

### Aviso sonoro y atención

El archivo `frontend/src/assets/panico-alerta.mp3` es el aviso de Pánico para la web. Vite lo incorpora al paquete como recurso de audio en línea para evitar una petición separada que el proxy de desarrollo rechazaba con HTTP 403. Funciona tanto bajo `/dev.comando/` como bajo `/comando/`. Mientras Consola esté abierta, cada usuario con alcance sobre el punto recibe el sonido automáticamente al llegar una alarma nueva. Se precarga el audio y se prepara con la primera interacción normal en Consola. La política del navegador puede impedir reproducirlo antes de cualquier interacción; en ese caso el aviso queda pendiente y se reintenta al interactuar. Si otro monitor reconoce la alarma antes de que este navegador pueda reproducirla, el aviso sigue pendiente hasta que se resuelva. Se reproduce una vez por evento y por sesión; el sonido no sustituye la alerta visual ni la persistencia. La atención muestra punto, puesto y agente, permite reconocer la alarma y exige describir la respuesta antes de resolverla.

## Socket existente

El gateway `cm-socket` actualmente publica por canales `persona.<persona_id>` para la app móvil. La Consola web no tiene todavía una suscripción autenticada para monitoristas. Publicar un pánico por un canal web sin control de acceso expondría datos de agente y ubicación. Por eso esta versión usa la API autenticada y consultas periódicas. Para avisos WebSocket a Consola se requiere definir con el equipo de `cm-socket` un canal restringido al alcance del monitor y una forma de autenticación; la persistencia y el contrato móvil no cambian.

## Despliegue

Aplicar `V170__operator_panic_alarm.sql` y registrar/publicar la interconexión 0047 en CORE antes de habilitar una prueba real. Si CORE aún no conoce ese ID, el evento permanece en la cola de SGI Operador y no se presenta como entregado.
