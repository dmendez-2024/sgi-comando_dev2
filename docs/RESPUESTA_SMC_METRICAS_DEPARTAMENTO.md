# Respuesta de SGI Comando: variables para métricas de departamento

**Para:** equipo SMC  
**Asunto:** Información disponible, limitaciones y consultas para definir las métricas por departamento  
**Fecha:** 27 de noviembre de 2026

Estimados:

Revisamos las ocho variables solicitadas para las métricas de Cobertura Operativa, Patrullas Cumplidas, Novedades Cerradas y Tiempo de Respuesta. SGI Comando dispone de registros individuales que sirven como fuente para las cuatro métricas; sin embargo, actualmente no podemos confirmar que exista una entrega consolidada a SMC que produzca las ocho variables por departamento y período bajo las definiciones solicitadas.

La revisión se realizó sobre el código local de SGI Comando, rama `sgiComandoDev`, que al momento de la revisión estaba cuatro commits detrás de `origin/sgiComandoDev`. No se consultó la base de producción ni se comprobó qué versión está desplegada. Por ello, las capacidades descritas deben contrastarse con la versión y los datos reales del ambiente antes de comprometer una entrega.

En esta respuesta, **Sí** significa que existe una fuente del dato en el modelo revisado; **En parte**, que solo está disponible para ciertos casos o requiere una definición o consolidación adicional. Ninguna de estas respuestas certifica que el dato esté completo en producción.

## Resumen de las ocho variables

| N.º | Variable solicitada | ¿SGI la registra? | Fuente disponible | Limitación para entregarla a SMC |
|---|---|---|---|---|
| 1 | Puestos o turnos que debían cubrirse | Sí | Turnos previstos por puesto y planes de asignación: `shift_occurrence`, `assignment_plan`. | Debemos acordar si se cuenta por punto, puesto o turno; qué planes y turnos se incluyen; y cómo se contabilizan turnos sin agente. |
| 2 | Puestos o turnos cubiertos | En parte | Relevos y evidencias operativas, como consignas confirmadas, patrullas iniciadas, tareas o reportes. | El dashboard usa evidencia de prestación; una actividad o un relevo no demuestra por sí solo presencia durante todo el turno. Debe definirse cómo contar coberturas parciales. |
| 3 | Patrullas programadas | En parte | Configuración de patrullas, horarios, puestos y ventanas; `patrol_definition`, `patrol_plan` y, en ciertos flujos, `patrol_occurrence`. | Falta validar un denominador íntegro y sin duplicados para todo el período, incluidas las patrullas esperadas en turnos sin agente o sin cierre sincronizado. Una definición de patrulla no equivale necesariamente a una sola ejecución esperada en el período. |
| 4 | Patrullas cumplidas | Sí | Ejecuciones en `patrol_execution` y resultados de hitos en `patrol_checkpoint_execution`; se registran resultados `COMPLETA` e `INCOMPLETA`. | Se debe acordar si `COMPLETA` es suficiente o si también se exigen hora, GPS o validación visual, y cómo se atribuye la ejecución al período y departamento. |
| 5 | Novedades exigibles | En parte | `operator_operational_report` registra incidentes, hallazgos y vulnerabilidades, con estados y fechas. | No identificamos una regla general implementada que determine cuáles de estas novedades son exigibles para la métrica de SMC. |
| 6 | Novedades cerradas | En parte | Para tareas gestionadas mediante STC, el estado `FINALIZED` y la decisión `FINALIZE` registran la confirmación de cierre recibida en Comando. | No hemos confirmado que ese flujo cubra todas las novedades que SMC quiere medir. Una novedad aprobada no es automáticamente una novedad cerrada. |
| 7 | Eventos o incidentes atendidos | En parte | Existen reportes operativos de incidentes y alarmas de pánico con estados de reconocimiento y resolución. | No identificamos una definición única de “atendido” para todos los tipos de eventos ni una clasificación general confirmada de falsas alarmas. |
| 8 | Minutos totales de respuesta | En parte | Para alarmas de pánico, `operator_panic_alarm` conserva fecha de activación, reconocimiento y resolución. | Puede calcularse el intervalo activación–reconocimiento cuando ambas fechas existen; no demuestra la hora de llegada al lugar ni cubre todos los eventos. Falta acordar el intervalo y el universo a medir. |

## 1. Cobertura operativa

### Información disponible

- Comando registra turnos previstos vinculados a puestos, planes de asignación y relevos.
- El indicador actual de cobertura del dashboard considera turnos terminados con relevo ejecutado o alguna evidencia operativa de prestación, como una consigna confirmada, una patrulla iniciada, una tarea o un reporte operativo.
- La ausencia de esos registros se trata como **ausencia de evidencia de prestación**; no constituye por sí sola una declaración laboral de inasistencia.
- Es posible identificar contexto de punto, puesto, turno y compañía en los registros correspondientes, sujeto a disponibilidad y relaciones de cada registro.

### Limitaciones y consultas a SMC y Operaciones

1. ¿Qué unidad debe contarse como “zona” para esta métrica: **punto, puesto o turno**? Por ejemplo, si un puesto tiene dos turnos el mismo día, ¿el denominador es uno o dos?
2. ¿Se incluyen turnos en planes borrador, solo planes publicados o también planes cerrados? ¿Se cuentan los turnos programados sin agente asignado?
3. ¿Qué evidencia es suficiente para declarar cubierto un turno: relevo ejecutado, cualquier actividad operativa o presencia durante todo el turno?
4. Si el agente llegó tarde, salió antes o no realizó relevo, ¿el turno cuenta como cubierto, parcialmente cubierto o no cubierto? ¿Se requiere una proporción por tiempo?
5. Para turnos que cruzan el límite del período, ¿se asignan al período de inicio, al de fin o se distribuyen?

El indicador actual del dashboard puede servir como punto de partida, pero no debe presentarse como cobertura completa del turno sin acordar estas reglas.

## 2. Patrullas cumplidas

### Información disponible

- SGI configura patrullas por punto y puesto, con hitos y, cuando corresponda, ventana programada.
- Las ejecuciones guardan inicio, finalización y resultado. Una patrulla puede finalizar `COMPLETA` o `INCOMPLETA`; los resultados de sus hitos se registran individualmente.
- Existen registros de patrullas no ejecutadas en determinadas fuentes y un proceso que puede crear omisiones al conciliar un turno completamente sincronizado.
- La integración actual de hechos individuales hacia SMC no equivale por sí sola a un denominador completo de patrullas esperadas para el departamento.

### Limitaciones y consultas a SMC y Operaciones

1. ¿La unidad del denominador es cada **ventana esperada por patrulla, puesto y turno**, incluso si nadie fue asignado o no se inició la patrulla?
2. ¿Una patrulla `COMPLETA` en SGI cuenta como cumplida, o además debe cumplir horario, ubicación GPS o revisión VISINT aprobada?
3. ¿Cómo debe contarse una patrulla `INCOMPLETA`, realizada fuera de horario o iniciada sin cierre al terminar el período?
4. ¿Cómo deben tratarse patrullas canceladas por orden del cliente, clima u otras causas? No identificamos una fuente general confirmada de motivo de cancelación para todos los casos.
5. Si una ejecución o evidencia llega después de la conciliación o del cierre del período, ¿el total debe corregirse? ¿Cómo debe informarse a SMC?
6. ¿Qué regla debe evitar duplicados cuando una patrulla se ejecuta entre cambios de versión o existen tanto una omisión como una ejecución posteriormente recibida?

Para el denominador se necesita evaluar las ventanas que debían ejecutarse, no solo contar las filas que ya existen en `patrol_execution`.

## 3. Novedades cerradas

### Información disponible

- SGI registra reportes de tipo incidente, hallazgo y vulnerabilidad en `operator_operational_report`, con fecha del hecho y fechas de creación y actualización.
- El flujo contempla estados como `PENDING`, `CONFIRMED`, `APPROVED`, `DISCARDED` y `FINALIZED`.
- Para el flujo integrado con STC, Comando recibe la finalización de la tarea, actualiza el estado y registra una decisión `FINALIZE`. La fecha de esa decisión representa el registro de la confirmación en Comando; debe distinguirse de la hora real en que STC ejecutó el cierre, si difieren.
- Algunos reportes incluyen contexto de punto, puesto y empleado, pero no todos los registros de consola tienen necesariamente un empleado o asignación.

### Limitaciones y consultas a SMC y Operaciones

1. ¿Cuáles tipos de novedad entran en la métrica: incidentes, hallazgos, vulnerabilidades y/o notificaciones de consola?
2. ¿Desde qué estado una novedad es **exigible**: al registrarse, al confirmarse o al aprobarse y asignarse para atención?
3. ¿Las novedades descartadas, duplicadas o falsas deben excluirse del denominador? ¿Cómo se identifican?
4. ¿Puede considerarse cerrada una novedad cuando está `FINALIZED` por confirmación de STC? ¿Qué criterio aplica a novedades que no pasan por STC?
5. Si una novedad se abrió en un período y se cerró en otro, ¿se cuenta en el período de apertura, en el de cierre o en ambos bajo reglas de cohorte?
6. ¿El cierre debe ocurrir dentro de un plazo? Si es así, ¿cuál es la fuente y cuál es el tratamiento de cierres tardíos?

## 4. Tiempo de respuesta

### Información disponible

Para el botón de pánico, SGI registra `triggered_at` —activación—, `acknowledged_at` —reconocimiento— y `resolved_at` —resolución—, así como quién reconoció o resolvió. Para alarmas con ambas marcas puede calcularse el tiempo entre activación y reconocimiento.

Ese intervalo mide el tiempo hasta que alguien reconoció la alarma en el sistema. No acredita necesariamente el despacho de personal ni la llegada física al lugar. No confirmamos marcas equivalentes para todas las fuentes de incidentes o eventos.

### Limitaciones y consultas a SMC y Operaciones

1. ¿El tiempo inicia con la activación en el dispositivo, la recepción en Comando u otra marca?
2. ¿Termina con el reconocimiento en consola, el despacho, la llegada al lugar o la resolución?
3. ¿El universo incluye solo alarmas de pánico o también incidentes, llamadas, alarmas externas y otras notificaciones?
4. ¿Qué significa “atendido”: `ACKNOWLEDGED`, `RESOLVED` u otro estado? ¿Qué se hace con eventos sin una de las marcas necesarias?
5. ¿Las falsas alarmas se excluyen? Si es así, ¿cuál es la clasificación oficial y dónde se registra?
6. ¿Los tiempos negativos, registros duplicados, eventos fuera de línea o correcciones posteriores deben excluirse o revisarse?

Con las reglas acordadas, el total de minutos y la cantidad deben calcularse sobre **el mismo conjunto de eventos válidos**. Un resultado sin marcas suficientes debe quedar sin dato, no convertirse automáticamente en cero minutos.

## Consultas transversales

1. **Departamento:** ¿Qué identificador utilizará SMC y cuál es su equivalencia oficial con la estructura de SGI —instancia, compañía, región, zona, punto o puesto—? Si una compañía o punto cambia de región, ¿se usa la estructura vigente hoy o la vigente cuando ocurrió el hecho?
2. **Período:** Confirmamos que la consulta propone del día 5 a las 00:00 al día 4 a las 23:59:59, hora de Ecuador. Para evitar pérdidas por fracciones de segundo, proponemos procesarlo como **inicio inclusivo del día 5 y fin exclusivo al inicio del día 5 siguiente**. ¿Es correcto? ¿Qué fecha determina el período en cada métrica?
3. **Identidad:** ¿Los agregados deben enviarse sin agente cuando la obligación pertenece al departamento y no hubo empleado asignado? Cuando exista persona asociada, ¿se requiere `persona_id` en el detalle?
4. **Fuentes y deduplicación:** ¿Qué registros se consideran una misma obligación o un mismo evento para evitar contar dos veces una ejecución, una omisión o una notificación vinculada a una novedad?
5. **Sin dato:** ¿Cómo espera SMC recibir una variable no disponible o un denominador sin registros: como valor nulo, estado no evaluable o mediante otro mecanismo? No proponemos reemplazar datos faltantes por cero.
6. **Correcciones y registros tardíos:** Si la operación cambia después de enviar los totales, ¿SMC acepta una versión corregida? ¿Qué identificador, fecha de corte y reglas de reemplazo utilizará?
7. **Entrega:** ¿SMC requiere detalle por registro, totales por departamento y período, o ambos? ¿Qué contrato, autenticación, periodicidad e identificadores se utilizarán? La consulta recibida no define todavía un contrato de entrega para estos agregados.
8. **Historial:** ¿Desde qué período necesita SMC la información? SGI debe verificar en producción desde cuándo existen datos completos y confiables antes de confirmar disponibilidad histórica.

## Siguiente paso propuesto

Solicitamos acordar primero las definiciones funcionales anteriores y la equivalencia de departamentos. Con esas respuestas podremos contrastar una muestra real de cada fuente, determinar qué variables se pueden consolidar con los datos existentes y cuáles requieren incorporar información adicional. Esta respuesta es un análisis de disponibilidad; no confirma un desarrollo, una fecha de entrega ni el estado de los datos en producción.
