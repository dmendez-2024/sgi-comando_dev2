# Contexto: que Recurso Humano use el ciclo que envía Comercial

Fecha: 24/12/2026 · Rama revisada: `sgiComandoDev`

## 1. Qué llega y dónde queda

SIC Comercial envía por puesto `rotation` y, en los cálculos nuevos, `rotation.cca`. SGI lo guarda en `post_planning_cycle_snapshot` (una fila por puesto).

| Columna | Origen | Ejemplo |
|---|---|---|
| `rotation_code` | `rotation.code` (trabajo-descanso) | `6-2` |
| `cycle_length_days` | `rotation.cycleLengthDays` (ciclo base) | `8` |
| `cca_status` | `verified_template`, `virtual_pool` o `pending` | `virtual_pool` |
| `cca_cycle_days` | `cca.cycleDays` (ciclo completo) | `16` |
| `cca_restart_day`, `cca_roles`, `cca_policy`, `cca_reason` | resto del bloque | |

Regla acordada con CRM (21/12/2026), implementada en `PostPlanningCycleSnapshot.effectiveCycleDays()`:

- `verified_template` o `virtual_pool`: manda `cca.cycleDays`.
- `pending`, otro estado o sin `cca`: manda `cycleLengthDays`.
- `roles` son roles teóricos de la plantilla, no personas.
- CRM no envía la plantilla día por día, solo el resumen.
- `cca` solo llega en altas y cambios nuevos; no hay reenvío masivo.

Detalle: `docs/PREGUNTAS_CRM_ROTACION_CCA_2026-12-21.md`.

## 2. Quién usa hoy el ciclo

| Módulo | Qué usa | Dónde |
|---|---|---|
| Asignaciones (proyección, copiar ciclo, etiqueta) | `effectiveCycleDays()` | `assignments/AssignmentResource.java` |
| Recurso Humano (utilización) | solo `rotation_code` | `rrhh/UtilizationDataService.java`, método `posts` |
| SIC DHO (consulta de nómina) | solo `rotationCode` | `rrhh/RrhhPayrollShiftService.java` |

## 3. Cómo calcula hoy Recurso Humano

- Toma `rotation_code` del puesto. No mira `cycle_length_days` ni `cca`.
- Solo reconoce `6-2`, `5-2`, `6-1`, `4-2` y `14-7` (`UtilizationEngine.ROT`).
- Si el código no está en esa lista, lo deduce del formato: `24/7` y `12/7` → `6-2`; `12/6` → `6-1`; `12/5` → `5-2`. Con otro formato, el puesto queda sin rotación.
- Con los días activos y libres infiere la fecha ancla y calcula la capacidad a 7 y 56 días.

El motor es una copia de la calculadora de Cajamarca (MUP V1.10). Cambiar sus reglas lo separa de la calculadora.

## 4. Qué cambia y qué no al usar `cca`

En un 6-2 con alternancia, `cca.cycleDays = 16` son dos vueltas de 6 trabajo + 2 descanso; la segunda cambia de franja. Los días trabajados son los mismos que con el ciclo de 8. Por eso, **usar 16 en la utilización no debería cambiar horas ni porcentaje** si las dos franjas duran lo mismo. No está probado.

El motor además necesita días activos y libres, y `cca.cycleDays` no dice cuántos son: no sirve como reemplazo directo de la rotación.

## 5. Brecha que sí afecta el resultado

Las rotaciones fuera de la lista (por ejemplo `1-1`) quedan sin evaluar cuando el formato tampoco permite deducirlas. En la base **local** (no DEV) hay 88 puestos activos así, casi todos `1-1`.

Consulta de solo lectura para medirlo en DEV:

```sql
SELECT c.rotation_code, p.format, count(*) AS puestos
  FROM post p LEFT JOIN post_planning_cycle_snapshot c ON c.post_id = p.id
 WHERE upper(p.commercial_status) = 'ACTIVE'
   AND coalesce(c.rotation_code,'') NOT IN ('6-2','5-2','6-1','4-2','14-7')
   AND replace(p.format,' ','') NOT IN ('24/7','12/7','12/6','12/5')
 GROUP BY 1,2 ORDER BY 3 DESC;
```

## 6. Por decidir antes de programar

1. Qué debe cambiar en Recurso Humano: **mostrar** el ciclo (base y completo), **calcular** rotaciones hoy no reconocidas, o ambas.
2. Si para rotaciones como `1-1` se interpreta el código `trabajo-descanso` aunque la calculadora no las tenga.
3. Si SIC DHO también necesita el ciclo en la consulta de nómina. Sería un cambio de contrato (`SIC_DHO_SGI_COM_0003_v001`).
