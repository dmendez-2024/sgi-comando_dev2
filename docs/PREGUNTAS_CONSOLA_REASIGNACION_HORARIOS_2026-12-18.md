# SGI Comando · Consola · Reasignación en Puestos con cualquier horario

**Preguntas para definir la regla · 18 de diciembre de 2026**

## Contexto

Al registrar una inasistencia (efectiva o programada) desde Consola, el sistema muestra los agentes de la Compañía
que pueden cubrir el turno, clasificados como **Libre** o **Adelanto**.

Hoy la regla compara horas **exactas**:

- **No puede (doblaría):** el agente tiene un turno que termina exactamente a la hora en que empieza el turno a cubrir.
- **Adelanto:** el agente tiene un turno que empieza exactamente a la hora en que termina el turno a cubrir.

Esto solo funciona cuando los turnos coinciden al minuto (por ejemplo, 07:00–19:00 y 19:00–07:00). En un Puesto con
otro horario (06:00–18:00, 08:00–20:00, turnos de 8 h, etc.) **nunca aparece un Adelanto**, y aparecen como
**Libres** agentes que en realidad doblarían turno.

### Propuesta

Medir el **descanso entre turnos** en lugar de comparar horas, con un solo parámetro: el **descanso mínimo (D)**.
Para cada agente, respecto del turno a cubrir (T):

| Situación del agente | Resultado |
|---|---|
| Tiene vacación, permiso o un turno que se cruza con T | **Ocupado** |
| Su último turno terminó menos de D horas antes del inicio de T | **No puede** (doblaría) |
| Su siguiente turno empieza menos de D horas después del fin de T | **Adelanto** (ese turno se le libera) |
| Ninguna de las anteriores | **Libre** |

Ejemplos con D = 12 h (valor solo ilustrativo):

| Turno a cubrir | Turno del agente | Regla actual | Regla propuesta |
|---|---|---|---|
| 06:00–18:00 | Entra hoy 19:00 | Libre (doblaría) | Adelanto |
| 08:00–20:00 | Salió hoy 07:00 | Libre (1 h de descanso) | No puede |
| 14:00–22:00 | Entra mañana 06:00 | Libre | Adelanto |
| 06:00–14:00 | Salió ayer 18:00 | Libre | Libre |
| 07:00–19:00 | Entra hoy 19:00 | Adelanto | Adelanto (sin cambio) |

---

## Preguntas

### 1. ¿Cuánto vale el descanso mínimo (D)?

- **A.** Un valor fijo para todos los Puestos. Indicar cuántas horas: ______
- **B.** Igual a la duración del turno que se cubre (12 h para turnos de 12 h, 8 h para turnos de 8 h).
- **C.** Otro criterio: ______

> Ejemplo para decidir: con A = 12 h, un agente que trabajó ayer 07:00–19:00 **no** podría cubrir hoy 06:00–18:00
> (descansó 11 h). Con A = 2 h sí podría.

**Respuesta:** ______

### 2. Agente con otro turno hoy que se cruza con el turno a cubrir y todavía no empieza

Ejemplo: se cubre 06:00–18:00 y el agente tiene otro Puesto hoy de 10:00–22:00.

- **A.** Ocupado: no aparece (regla actual).
- **B.** Adelanto: aparece y, si se le elige, se le libera su turno de 10:00–22:00 (queda un hueco en su otro Puesto).

**Respuesta:** ______

### 3. Inasistencia efectiva: ¿desde cuándo se mide el descanso?

Ejemplo: el turno a cubrir empezó a las 06:00 y el reemplazo llega a las 10:00. El agente salió de su último turno a las 23:00
del día anterior.

- **A.** Desde el inicio del turno a cubrir (06:00): descansó 7 h.
- **B.** Desde la hora en que realmente entra a cubrir (10:00): descansó 11 h.

**Respuesta:** ______

### 4. ¿Cuántos turnos libera un Adelanto?

Solo aplica si D es amplio. Ejemplo con turnos de 8 h y D = 24 h: se cubre 06:00–14:00 y el agente tiene turnos
16:00–00:00 hoy (2 h después) y 08:00–16:00 mañana (18 h después). Los dos empiezan dentro del margen D.

- **A.** Solo el siguiente turno (16:00–00:00).
- **B.** Todos los que empiezan dentro del margen D.

**Respuesta:** ______

---

**Notas:** la regla actual está en `OperationResource.coverageOptions` (commit `bd6c12b4`, 17/12/2026). No se cambiará
código hasta tener estas respuestas.
