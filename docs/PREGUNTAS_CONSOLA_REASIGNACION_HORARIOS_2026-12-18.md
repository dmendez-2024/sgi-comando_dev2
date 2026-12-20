# SGI Comando · Consola · Reasignación en Puestos con cualquier horario

**Preguntas, respuestas y regla aplicada · 18 de diciembre de 2026**

## Contexto

Al registrar una inasistencia (efectiva o programada) desde Consola, el sistema muestra los agentes de la Compañía
que pueden cubrir el turno, clasificados como **Libre** o **Adelanto**.

La regla anterior comparaba horas **exactas**:

- **No puede (doblaría):** el agente tiene un turno que termina exactamente a la hora en que empieza el turno a cubrir.
- **Adelanto:** el agente tiene un turno que empieza exactamente a la hora en que termina el turno a cubrir.

Esto solo funcionaba cuando los turnos coinciden al minuto (por ejemplo, 07:00–19:00 y 19:00–07:00). En un Puesto con
otro horario (06:00–18:00, 08:00–20:00, turnos de 8 h, etc.) **nunca aparecía un Adelanto**, y aparecían como
**Libres** agentes que en realidad doblarían turno.

### Propuesta inicial

Medir el **descanso entre turnos** en lugar de comparar horas, con un solo parámetro: el **descanso mínimo (D)**.
Para cada agente, respecto del turno a cubrir (T):

| Situación del agente | Resultado |
|---|---|
| Tiene vacación, permiso o un turno que se cruza con T | **Ocupado** |
| Su último turno terminó menos de D horas antes del inicio de T | **No puede** (doblaría) |
| Su siguiente turno empieza menos de D horas después del fin de T | **Adelanto** (ese turno se le libera) |
| Ninguna de las anteriores | **Libre** |

---

## Preguntas y respuestas

### 1. ¿Cuánto vale el descanso mínimo (D)?

- **A.** Un valor fijo para todos los Puestos.
- **B.** Igual a la duración del turno que se cubre.
- **C.** Otro criterio.

**Respuesta:** C. No hay un valor fijo:

- **Descanso previo:** equivalente a la duración del turno anterior del agente.
- **Descanso posterior:** equivalente a la duración efectiva de la jornada cubierta.

### 2. Agente con otro turno que se cruza con el turno a cubrir y todavía no empieza

Ejemplo: se cubre 06:00–18:00 y el agente tiene otro Puesto hoy de 10:00–22:00.

- **A.** Ocupado: no aparece.
- **B.** Adelanto: aparece y, si se le elige, se le libera su turno de 10:00–22:00.

**Respuesta:** A. Si el agente tiene un turno que se superpone parcial o totalmente con el turno a cubrir, se
considera ocupado.

### 3. Inasistencia efectiva: ¿desde cuándo se mide el descanso?

Ejemplo: el turno a cubrir empezó a las 06:00 y el reemplazo llega a las 10:00. El agente salió de su último turno a
las 23:00 del día anterior.

- **A.** Desde el inicio del turno a cubrir (06:00): descansó 7 h.
- **B.** Desde la hora en que realmente entra a cubrir (10:00): descansó 11 h.

**Respuesta:** B. En la inasistencia efectiva el descanso se calcula hasta la hora de incorporación del reemplazo. En
la inasistencia programada se considera el inicio previsto del turno.

### 4. ¿Cuántos turnos libera un Adelanto?

- **A.** Solo el siguiente turno.
- **B.** Todos los que empiezan dentro del margen.

**Respuesta:** A. El Adelanto se permite únicamente cuando implica liberar un solo turno posterior. Si afecta dos o más
turnos, el agente no puede ser seleccionado.

### Indicaciones adicionales

- Las reglas aplican para cualquier horario y duración de turno.
- El turno liberado queda pendiente de cobertura y conserva su trazabilidad, sin afectar las demás asignaciones
  publicadas.

---

## Regla aplicada

Aplica solo a la reasignación desde Consola (inasistencia efectiva y programada). Asignaciones (Drag & Drop, Publicar,
proyección de 56 días) conserva su regla de auto-relevo.

### Definiciones

- **T:** el turno a cubrir.
- **Incorporación (I):** en la inasistencia programada, el inicio previsto de T; en la efectiva, el momento en que se
  aplica la cobertura (Finalizar).
- **Jornada cubierta:** desde I hasta el fin de T.
- Solo se consideran los turnos **publicados** del agente, en cualquier Puesto de la Compañía.

### Evaluación de cada agente

| Paso | Condición | Resultado si no se cumple |
|---|---|---|
| 0. Disponibilidad | Sin vacaciones, permisos u otra indisponibilidad durante T | **Ocupado** (no aparece) |
| 1. Cruce | Ningún turno suyo se superpone con la jornada cubierta | **Ocupado** (no aparece) |
| 2. Descanso previo | Desde el fin de su último turno hasta I pasa al menos la duración de ese turno | **No puede** (no aparece) |
| 3. Descanso posterior | Ningún turno suyo empieza, desde el fin de T, antes de que pase la duración de la jornada cubierta | Un solo turno liberable → **Adelanto**. Dos o más, o uno que no se puede liberar → **No puede** |
| — | Cumple todo | **Libre** |

### Ejemplos

| Caso | Turnos del agente | Regla anterior | Regla aplicada |
|---|---|---|---|
| Programada 06:00–18:00 | Salió hoy 06:00 de un turno de 12 h | No puede | No puede (0 h de descanso, necesita 12) |
| Programada 08:00–20:00 | Salió hoy 07:00 de un turno de 12 h | Libre | **No puede** (1 h, necesita 12) |
| Programada 06:00–18:00 | Ayer 07:00–15:00 (8 h) | Libre | Libre (15 h ≥ 8) |
| Programada 14:00–22:00 | Hoy 22:00–06:00 (8 h) | Libre | Libre (8 h ≥ 8) |
| Programada 06:00–18:00 | Entra hoy 19:00 | Libre (doblaba) | **Adelanto** |
| Programada 06:00–18:00 | Entra mañana 05:00 | Libre | **Adelanto** (11 h, necesita 12) |
| Programada 06:00–18:00 | Entra mañana 06:00 | Libre | Libre (12 h) |
| Programada 06:00–18:00 | Hoy 19:00–23:00 y mañana 02:00–06:00 | Libre | **No puede** (afectaría 2 turnos) |
| Programada 07:00–19:00 | Entra hoy 19:00 | Adelanto | Adelanto (sin cambio) |
| Efectiva 06:00–18:00, entra 10:00 | Salió ayer 23:00 de un turno de 12 h | Libre | **No puede** (11 h, necesita 12) |
| Efectiva 06:00–18:00, entra 10:00 | Salió ayer 22:00 de un turno de 12 h | Libre | Libre (12 h) |
| Efectiva 06:00–18:00, entra 10:00 | Entra mañana 02:00 | Libre | Libre (cubrió 8 h, descansa 8 h) |
| Efectiva 06:00–18:00, entra 10:00 | Entra mañana 01:00 | Libre | **Adelanto** (7 h, necesita 8) |
| Efectiva 06:00–18:00, entra 17:00 | Trabajó 22:00–07:00 (9 h) | Ocupado | Libre (no se cruza con 17:00–18:00 y descansó 10 h) |

### Interpretaciones aplicadas

Las respuestas dejaban tres puntos abiertos. Se aplicó lo siguiente:

1. **Hora de incorporación en la efectiva:** el momento en que se pulsa Finalizar. Consola no tiene un campo de hora
   estimada de llegada; si se quiere contar el tiempo de traslado, habría que agregarlo.
2. **Cruce en la efectiva:** se compara contra la parte que realmente se cubre (de la incorporación al fin del turno),
   no contra todo el turno. Un turno que terminó antes de la incorporación no deja ocupado al agente, pero sí cuenta
   para el descanso previo.
3. **Duración del turno anterior:** la duración programada del turno, aunque el agente lo haya cubierto solo en
   parte.

Además:

- Un turno dentro del descanso posterior que está en un plan **Cerrado**, o que es de un Puesto de Coordinación, no se
  puede liberar: el agente sale como **No puede**.
- Las indisponibilidades (vacaciones, permisos) se siguen comparando contra todo el turno, como antes.

### Turno liberado por Adelanto

Ya se cumplía antes del cambio (`AssignmentResource.releaseUpcomingForAdvance`):

- el turno queda sin agente, pendiente de cobertura, y puede reasignarse;
- se registra el evento `ADELANTO_RELEASED` con el motivo y queda en el historial del plan;
- solo se libera ese turno y solo si su plan está Publicado; las demás asignaciones no cambian.

---

## Implementación

| Archivo | Cambio |
|---|---|
| `backend/.../operation/CoverageRestRule.java` | Nuevo. Regla aislada: cruce, descanso previo y posterior, Adelanto. |
| `backend/.../operation/OperationResource.java` | `coverageOptions` usa la regla para armar la lista de agentes. Al Finalizar se vuelve a calcular, así que la lista y la validación coinciden. |
| `backend/.../assignments/AssignmentResource.java` | Solo para la cobertura desde Consola de un turno en curso: el cruce y el auto-relevo se miden desde la hora de incorporación (interpretación 2). Sin cambios para Asignaciones. |
| `backend/.../operation/CoverageRestRuleTest.java` | Nuevo. 13 pruebas con distintos horarios y duraciones. |
| `backend/.../operation/OperationResourceTest.java` | Prueba de base de datos actualizada: el turno siguiente empieza 1 h después del turno cubierto y debe ofrecerse como Adelanto. |

El frontend no necesitó cambios: muestra Adelanto o Libre según lo que envía el backend.

### Estado de las pruebas

- `CoverageRestRuleTest`: 13/13 correctas.
- `IncidentCoverageRolePolicyTest`: 6/6 correctas.
- `OperationResourceTest`: pendiente. La base de pruebas `sgi_comando_test` perdió sus datos semilla (Puesto
  `50000000-…-0001` y usuarios de prueba), y la prueba falla al preparar sus datos, antes de llegar al código nuevo.

**Notas:** la regla anterior estaba en `OperationResource.coverageOptions` (commit `bd6c12b4`, 17/12/2026). Los cambios
de esta regla aún no están en commits.
