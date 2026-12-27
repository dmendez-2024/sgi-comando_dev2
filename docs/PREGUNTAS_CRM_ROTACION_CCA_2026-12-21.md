# Preguntas para CRM sobre el bloque `cca` de la rotación del Puesto

Fecha: 21/12/2026 · Integración: catálogo comercial CRM → SGI Comando · Pantalla afectada: Asignaciones (proyección a 56 días)

## Qué estamos recibiendo

En el catálogo comercial, cada Puesto trae ahora este bloque de rotación:

```json
"rotation": {
  "code": "6-2",
  "cycleLengthDays": 8,
  "name": "Clásica",
  "cca": {
    "status": "verified_template",
    "cycleDays": 16,
    "restartDay": 17,
    "roles": 3,
    "policy": "alternancia"
  }
}
```

## Qué hace hoy SGI Comando con ese bloque

- Lee y guarda **solo** `code` y `cycleLengthDays`. Los dos son obligatorios; `cycleLengthDays` debe estar entre 1 y 366.
- **No guarda** `name` ni `cca`. El contrato vigente del catálogo no los define.
- Para proyectar las asignaciones a 56 días, SGI repite lo asignado en cada turno del Puesto cada `cycleLengthDays` días. En un 6-2, cada **8 días**.

## Por qué preguntamos

Así entendemos el bloque `cca`. Es una lectura nuestra, no una definición recibida:

- El ciclo completo dura 16 días y vuelve a empezar el día 17.
- "Alternancia" significa que el agente cambia de turno entre un bloque de 8 días y el siguiente: 6 días, 2 francos, 6 noches, 2 francos.
- Se necesitan 3 roles para cubrir el Puesto.

Si esa lectura es correcta, repetir cada 8 días deja a cada agente fijo en el mismo turno y la alternancia día/noche se pierde. Para esos Puestos SGI tendría que repetir cada 16 días.

## Preguntas

### 1. Significado de `cca`

¿Qué significan las siglas CCA y qué describe exactamente el bloque?

**Respuesta de CRM (21/12/2026):** CCA = Ciclo Completo de Asignación. Lo calcula la calculadora de SIC: a partir de las franjas del Puesto y de la rotación busca una plantilla de roles teóricos (A, B, C…) que lo cubra y comprueba en cuántos días el patrón vuelve al inicio. Es informativo para CRM: no cambia FHT, ICL, NARE, MARE ni el precio.

### 2. Cuál de los dos ciclos manda

El bloque trae `cycleLengthDays: 8` y `cca.cycleDays: 16`. ¿Cuál debe usar SGI para repetir las asignaciones hacia el futuro?

- [x] a) `cca.cycleDays` (16) cuando el bloque `cca` viene informado, y `cycleLengthDays` cuando no viene.
- [ ] b) Siempre `cycleLengthDays` (8). El bloque `cca` es solo informativo.
- [ ] c) Otra regla: ____________________

**Respondida el 21/12/2026:** `cca.cycleDays` (16).

### 3. `cycleLengthDays` hacia adelante

¿`cycleLengthDays` seguirá llegando con el ciclo base (8 en un 6-2), o en algún momento pasará a traer el ciclo completo (16)?

- [ ] a) Se mantiene como ciclo base.
- [ ] b) Cambiará al ciclo completo. ¿Desde cuándo? ____________________

**Respondida el 21/12/2026:** "Ahora será: `cca.cycleDays`". El ciclo que usa SGI pasa a ser `cca.cycleDays`.

**Respuesta de CRM (21/12/2026):** `cycleLengthDays` sigue llegando como ciclo base de la rotación (8 en un 6-2) y no cambia de significado. El ciclo completo solo viene en `cca.cycleDays`.

### 4. `restartDay`

¿`restartDay` es siempre `cycleDays + 1`, o puede traer otro valor?

- [x] a) Siempre es `cycleDays + 1`.
- [ ] b) Puede ser distinto. ¿En qué caso y qué significa? ____________________

**Respondida el 21/12/2026:** sí, siempre.

**Respuesta de CRM (21/12/2026):** confirmado en su código. `restartDay` solo viene cuando `status` no es `pending`.

### 5. `roles`

¿Qué cuenta `roles: 3`?

- [ ] a) Agentes distintos necesarios para cubrir el Puesto durante el ciclo.
- [ ] b) Tipos de rol (por ejemplo: titular día, titular noche, sacafranco).
- [x] c) Otra cosa: cantidad de roles teóricos de la plantilla.

Lo preguntamos porque tres agentes en 6-2 suman 36 turnos en 16 días y un Puesto 24/7 necesita 32.

**Respuesta de CRM (21/12/2026):** son roles teóricos (A, B, C…), cada uno sigue la rotación con un desfase propio. No son personas ni tipos de rol. Con rotación abierta (Clásica) los roles pueden sumar más turnos de los necesarios (36 frente a 32): esa holgura es lo que marca `status: "virtual_pool"`. Con rotación cerrada la plantilla cubre exacto y sale `verified_template`.

### 6. `policy`

¿Qué valores puede traer `policy` además de `alternancia`, y qué significa cada uno?

**Respuesta de CRM (21/12/2026):** `alternancia` era ilustrativo; no viaja así. Solo hay dos valores, en texto:

| Valor | Cuándo |
|---|---|
| `Franja fija` | El Puesto tiene una sola franja. El rol siempre trabaja la misma. |
| `Alternancia de franjas después del descanso` | El Puesto tiene 2 o más franjas. Después de cada descanso el rol pasa a la franja siguiente. |

### 7. `status`

¿Qué valores puede traer `status` además de `verified_template`? ¿Qué debe hacer SGI cuando la plantilla no está verificada?

- [x] a) Ignorar el bloque `cca` y usar `cycleLengthDays`.
- [ ] b) No proyectar ese Puesto y avisar al coordinador.
- [ ] c) Otra regla: ____________________

**Respuesta de CRM (21/12/2026):** 

| Valor | Significado | Qué viaja |
|---|---|---|
| `verified_template` | Plantilla verificada: cubre el Puesto exacto y se repite en `cycleDays`. | `status`, `cycleDays`, `restartDay`, `roles`, `policy` |
| `virtual_pool` | Plantilla verificada con disponibilidad sobrante (rotación abierta). | Igual que `verified_template` |
| `pending` | El simulador de CRM no pudo certificar un ciclo. Se requiere el motor de SGI. | Solo `status` y `reason` |

Con `verified_template` y `virtual_pool`, usar `cca.cycleDays`. Con `pending`, o si `cca` no viene, usar `cycleLengthDays`. La validación de `restartDay` no debe aplicarse a un `cca` `pending`. Un 6-2 en 24/7 con rotación Clásica normalmente sale `virtual_pool`.

### 8. Para qué Puestos llega `cca`

¿El bloque `cca` es opcional? ¿Para qué rotaciones y formatos llega?

- [ ] a) Solo para Puestos con turno de día y de noche (24/7).
- [ ] b) Para todos los Puestos con rotación 6-2, incluidos los de un solo turno (12/7, 16/6).
- [x] c) Para todas las rotaciones.
- [ ] d) Otra regla: ____________________

En un Puesto de un solo turno no hay turno contrario al cual alternar. Si `cca` llega para esos Puestos, ¿qué significa `alternancia` ahí?

**Respuesta de CRM (21/12/2026):** llega en todos los Puestos de personal, de cualquier rotación y formato, cuyo cálculo se guardó con la versión de la calculadora que ya calcula CCA. Es opcional: no llega en cálculos antiguos ni en Puestos electrónicos (OBSINT). En un Puesto de un solo turno `policy` llega como `Franja fija`.

### 9. La plantilla día por día

El bloque trae solo un resumen (16 días, 3 roles, alternancia). ¿CRM enviará también la plantilla completa, es decir, qué rol trabaja qué turno en cada uno de los 16 días?

- [ ] a) Sí. ¿En qué campo y con qué formato? ____________________
- [x] b) No. El coordinador sigue asignando el ciclo a mano en SGI y el bloque solo indica cada cuántos días se repite.

**Respuesta de CRM (21/12/2026):** por ahora no. SIC calcula la plantilla completa pero solo envía el resumen. Si SGI la necesita se puede agregar (por ejemplo `cca.bands` y `cca.rows`), acordando el formato.

### 10. `name`

¿SGI debe guardar y mostrar `name` ("Clásica") junto al código de la rotación?

- [ ] a) Sí.
- [ ] b) No, es solo de referencia para CRM.

**Respuesta de CRM (21/12/2026):** es decisión de SGI. SIC lo envía como nombre comercial de la rotación (Clásica, Semanal, Campamento, Distendida, Extendida). **Pendiente de decidir en SGI.**

### 11. Puestos ya enviados

¿CRM reenviará el catálogo de los Puestos existentes con el bloque `cca`, o solo llegará en altas y cambios nuevos?

- [ ] a) Se reenvían todos. ¿Cuándo? ____________________
- [x] b) Solo en altas y cambios nuevos.

**Respuesta de CRM (21/12/2026):** `cca`, `name` y el nuevo `code` (`6-2`) solo llegan en altas y cambios enviados después del despliegue de CRM, y solo si el cálculo tiene CCA. No hay reenvío masivo programado.

## Datos de referencia

Rotaciones que SGI tiene registradas hoy en DEV, por formato del Puesto (las más frecuentes):

| Rotación | Ciclo guardado | Formato | Puestos |
|---|---|---|---|
| 6-2 | 8 días | 24/7 | 446 |
| 1-1 | 2 días | 12/1 | 210 |
| 6-2 | 8 días | 12/7 | 116 |
| 4-2 | 6 días | 24/7 | 76 |
| 6-1 | 7 días | 12/6 | 65 |
| 5-2 | 7 días | 12/5 | 56 |
| 14-7 | 21 días | 24/7 | 34 |
| 6-2 | 8 días | 16/6 | 33 |

Si `cca` aplica también a 4-2, 6-1 y 14-7 en Puestos 24/7, necesitamos el mismo detalle para esas rotaciones.

## Estado al 22/12/2026

CRM respondió las 11 preguntas el 21/12/2026 (`RESPUESTAS_CRM_ROTACION_CCA_2026-12-21.md`).

SGI Comando quedó ajustado a esas respuestas (cambio sin comitear ni desplegar):

- Guarda el bloque `cca` completo tal como llega, incluido `reason` cuando el estado es `pending`.
- Asignaciones usa `cca.cycleDays` como ciclo del Puesto solo cuando `status` es `verified_template` o `virtual_pool`: en la proyección a 56 días, en "copiar ciclo" y en la etiqueta "Ciclo N días". Con `pending`, con otro estado o sin `cca`, usa `cycleLengthDays`.
- Un `cca` `pending` se acepta sin validar: no hace fallar el catálogo.
- En los demás estados rechaza el catálogo (422) si `cca.cycleDays` está fuera de 1 a 366 o si `restartDay` no es `cycleDays + 1`.
- `policy` admite hasta 120 caracteres (el texto más largo de CRM tiene 43).

Pendientes de decidir:

1. Si SGI guarda y muestra `name` junto al código de la rotación (pregunta 10).
2. Si SGI necesita la plantilla día por día y con qué formato (pregunta 9).
3. Si se pide a CRM un reenvío de los Puestos existentes (pregunta 11). Mientras no llegue un alta o cambio nuevo, esos Puestos siguen con su ciclo base.

## Observaciones
