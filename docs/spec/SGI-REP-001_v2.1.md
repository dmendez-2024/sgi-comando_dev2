# SGI-REP-001 — Reportería Operacional Automática

**Especificación funcional/técnica para Sistemas y su plataforma de desarrollo asistido por IA**  
**Versión:** 2.1 — alineación del dashboard SGI y embudo VISINT/COMANDO/Sanciones (15-nov-2026)  
**Organización:** Cajamarca Protective Services  
**Plataformas fuente:** SGI: Comando / SGI: Operador, con dependencias de CORE, IDENT, SIC: RRHH y VISINT cuando proceda  
**Ubicación en SGI:** `Reportes → Reportería Ad-Hoc`  
**Propietario funcional:** Dirección Nacional de Operaciones  
**Audiencia:** Directorio, Presidencia, Gerencia General, Dirección Nacional de Operaciones y coordinaciones autorizadas  
**Estado:** decisiones confirmadas incorporadas. Desarrollo de plantillas, cálculo de porcentajes y orquestación habilitado; mapeos específicos de las tarjetas de SGI y calibración de NDO requieren validación antes de UAT final.

> **Prioridad de esta especificación:** las decisiones explícitas de v2.1 prevalecen sobre las plantillas y fórmulas porcentuales de v2.0; el calendario y el catálogo v2.0 permanecen. No reabrir ni modificar los módulos UAT de SGI previamente congelados; implementar reportería como capacidad nueva y versionada. **No modificar la fórmula NDO v1.0.**

## 1. Objetivo y reglas rectoras

Generar automáticamente informes PDF que permitan identificar y cuantificar las desviaciones de la prestación del servicio de seguridad por turno, por compañía y por semana. Las cifras mostradas deben ser precisas, trazables y fundamentalmente **negativas** (faltos, puestos descubiertos, consignas no ejecutadas, minutos de demora), no porcentajes positivos de desempeño que oculten problemas.

1. Mantener una **Nota de Desempeño Operacional (NDO)** exigente entre 0 y 100, calculada con las **10 dimensiones NDO v1.0**, que no son idénticas a las diez tarjetas de presentación del dashboard, y con sus topes de severidad.
2. Presentar **exactamente las diez métricas oficiales visibles de SGI: Comando** y su referencia **PM14** (14 turnos anteriores comparables, excluido el actual). Mantener las unidades originales del dashboard (recuento, porcentaje/índice o composición) sin transformar porcentajes en absolutos si no existe definición de negocio aprobada.
3. Mostrar en el **informe nacional** el ranking de las **siete compañías operativas** por NDO individual.
4. Publicar los archivos en `Reportería Ad-Hoc`, con control de permisos del servidor y versiones inmutables.
5. Emitir dos informes nacionales diarios (uno por turno) y siete informes individuales de compañía por cada turno.
6. Emitir el **consolidado nacional semanal cada lunes a las 07:50**, **después de que termine y se consolide el nocturno domingo→lunes**.
7. Conservar en cada documento la identidad corporativa y los desgloses tabulares exactos de **Cobertura** y **Consignas** descritos abajo.

## 2. Alcance y catálogo vigente v2.1 (sin cambios respecto de v2.0)

### 2.1 Compañías operativas (7)

1. Rumiñahui
2. Lautaro
3. Galvarino
4. Yupanqui
5. Urraca
6. Huayna Cápac
7. Guaicapuro

**Kaibil** es administrativa y no participa en el ranking operativo. Utilizar los identificadores reales del maestro de Compañías; los nombres de arriba son etiquetas de presentación.

### 2.2 Productos y cantidad

| Código | Producto | Ámbito | Frecuencia | Cantidad por ejecución |
|---|---|---|---|---:|
| `REP-T-NAC` | Informe nacional de turno | Nacional | Diurno y nocturno todos los días | 1 PDF / turno |
| `REP-T-CIA` | Informe individual de compañía por turno | Una compañía | Diurno y nocturno todos los días | 7 PDF / turno |
| `REP-S-NAC` | Consolidado nacional semanal | Nacional | Lunes 07:50, tras cierre nocturno domingo | 1 PDF / semana |

**Volumen nominal:** 8 PDFs diurnos + 8 nocturnos = **16 PDFs por día**; **1 PDF nacional semanal** adicional. Una compañía sin actividad programada debe aparecer con `SIN OPERACIÓN` o `NO EVALUABLE`, no con cero incumplimientos ficticios ni nota 100 por defecto.

**Control de alcance:** el pedido actual menciona **solo un consolidado semanal nacional**. Los informes semanales independientes por compañía y por cliente contemplados en v1.0 **no forman parte del alcance de implementación inmediata hasta confirmación adicional**. Se dejan como posible extensión, no como funcionalidades a construir en este entregable.

## 3. Calendario, turnos y semántica temporal

**Zona horaria:** `America/Guayaquil` para Ecuador. En todas las persistencias, registrar instantes completos con zona/offset; no interpretar horas locales como UTC.

| Disparador | Hora local | Informes | Turno evaluado |
|---|---|---|---|
| Generación diaria matutina | **07:50**, todos los días | `REP-T-NAC` + 7 `REP-T-CIA` | **Nocturno** que empezó la noche anterior y terminó esa mañana |
| Generación diaria vespertina | **19:50**, todos los días | `REP-T-NAC` + 7 `REP-T-CIA` | **Diurno** terminado esa tarde |
| Generación semanal | **Lunes 07:50** | **1 `REP-S-NAC`** | **Semana operativa lunes→domingo**, incluyendo el último **nocturno del domingo que acaba el lunes** |

### 3.1 Cierre de semana confirmado

La semana operativa se compone de **siete turnos diurnos y siete turnos nocturnos**, cuyos **días operativos de inicio** van de lunes a domingo. Ejemplo conceptual:

- Incluye: diurnos del lunes al domingo de la semana evaluada.
- Incluye: nocturnos **lunes→martes**, ..., **domingo→lunes siguiente**.
- El último evento temporal de la semana es el **cierre efectivo del nocturno de domingo**, en la mañana del lunes siguiente.
- **El lunes a las 07:50** debe lanzarse el cierre nocturno normal y, **cuando su consolidación haya terminado**, generar el `REP-S-NAC` de esa semana. Si ambos son disparados a las 07:50, la dependencia se resuelve con jobs / estados / evento de cierre, **no por el orden arbitrario de dos cron jobs**.
- El lunes diurno del nuevo ciclo **no se incluye** en la semana anterior.

**Importante:** 07:50 y 19:50 son horas de **generación programada**, no prueba de que todos los Puestos tengan un mismo horario contractual. La exposición real de cada servicio se calcula con su turno/cronograma configurado. Si una fuente o turno todavía no cerró, emitir `PENDIENTE / INCOMPLETO`, no cifras definitivas inventadas. Reintentar idempotentemente hasta cumplir integridad de datos.

### 3.2 Identidad de turno y límites

Guardar para cada reporte: `shift_id`, `shift_type`, `operational_date`, `period_start`, `period_end`, `cutoff_at`, `generated_at`, país, compañía, versión del algoritmo y versión del PDF. El nocturno se atribuye al **día de inicio operativo** (domingo, aunque cierre el lunes).

## 4. Plantillas PDF — exactamente tres páginas funcionales

**Formato:** A4 vertical; acabado editorial premium (azul petróleo / marfil / acentos champán y rojo reservado para alertas), textos, líneas y tablas **vectoriales**; logos auténticos en máxima resolución o vector. Sin imágenes de páginas completas, sin distorsión de logo y sin cifras simuladas en producción.

**Identidad gráfica por alcance:**

- **Nacional** (`REP-T-NAC`, `REP-S-NAC`): logo oficial **Cajamarca Protective Services** en la cabecera.
- **Compañía** (`REP-T-CIA`): logo **Cajamarca Protective Services + logo particular de la compañía operativa**. Resolver el logo particular desde un repositorio/maestro de marcas validado; si está ausente, estado `LOGO_PENDIENTE` y fallback transparente a logo corporativo, **no inventar el logo**.
- No agregar una página de portada separada: la **página 1** integra una cabecera editorial elegante para respetar la estructura solicitada de tres páginas.
- La **fórmula NDO no se imprime** en PDF; únicamente la nota final, su clasificación y, opcionalmente, estado de integridad. Sí va completa en esta especificación.

### Página 1 — Resumen de métricas (alineado al Dashboard Nacional de SGI: Comando)

**Decisión final de presentación:** las **diez métricas visibles** en la página 1 son las **diez primeras tarjetas del dashboard adjunto el 15-nov-2026**. No sustituirlas por las diez variables de cálculo de NDO. De las doce tarjetas observadas, **excluir** de esta página `Experiencia del cliente` e `Índice de riesgo operacional`, salvo cambio futuro formal.

1. Cabecera: logo(s), título, `NACIONAL` o compañía, país, turno/semana, rango exacto, hora de corte, versión y estado de completitud.
2. **NDO** principal 0–100 (o `ND / NO EVALUABLE`) y clasificación editorial. **No imprimir fórmula NDO**.
3. Tabla de **diez métricas del dashboard** con desglose **diurno / nocturno**, valor del período, **media por turno** y **PM14**; conservar cada unidad y aclarar el tipo de agregación (flujo, stock, índice o porcentaje).
4. **Nacional solamente:** ranking de las siete compañías operativas por su NDO **individual del mismo período**. Un reporte de compañía no expone el ranking ni datos de sus pares.
5. Datos ausentes: `ND`, `INCOMPLETO` o `N/A` según corresponda; nunca sustituirlos por 0 ni 100.

#### 4.1.1 Diccionario de las 10 tarjetas visibles

| Código de presentación | Nombre de la tarjeta SGI: Comando | Valor esperado y unidad | Observación técnica |
|---|---|---|---|
| `D01` | **Puntos sin cobertura** | N.º de Puntos con incumplimiento; no Puestos | Distinguir recuento por turno de la suma semanal de Punto×turno. |
| `D02` | **Puestos sin cobertura idónea** — *Índice de Desempeño* | Porcentaje: puestos con ID insuficiente / puestos evaluados × 100. Unidad: **Puestos** (no Puntos). | Misma población que `D01`/Puestos sin cobertura (turno requerido evaluado). Un puesto tiene ID insuficiente si, en el período, al menos un agente que efectivamente lo cubrió tenía un ID vigente al momento del relevo menor al mínimo de su TIER (I 6,5; II 7,5; III 8,5; IV 9,5; sin TIER, 6,5). Sin relevo o sin ID evaluable no es insuficiente y permanece en el denominador. El porcentaje mide incumplimiento: no convertirlo en penalización sin definición aprobada. Fuente: `/api/dashboard/suitability` (`idGapPct`) y `ReportingSource` (D02). |
| `D03` | **Puntos sin cobertura no idónea** — *Índice de Compatibilidad* | N.º/índice oficial de SGI, según contrato | En la captura: 0. Verificar etiqueta y unidad literal contra el código/servicio fuente. |
| `D04` | **Faltos registrados** | N.º de faltos | No confundir con Puestos distintos afectados. |
| `D05` | **Relevos tardíos** | N.º de relevos tardíos | Diferente del tiempo promedio/máximo/mínimo de relevo de faltos de página 2. |
| `D06` | **Incumplimiento de consignas** | **Índice/porcentaje oficial** del dashboard | En la captura: 99,1 %. **Su semántica necesita validación**: no convertirlo automáticamente en 0,9 % ni en 99,1 % de fallos. |
| `D07` | **Incidentes críticos abiertos** | N.º de incidentes abiertos al corte | Métrica de estado (*stock*), no suma de incidencias repetidas por turno. |
| `D08` | **Incumplimiento de ruta de supervisión** | N.º de rutas incumplidas | Denominador de NDO: rutas exigibles. |
| `D09` | **Factor hombre** | Desglose `FHT`, `Disponible`, **`Exceso`** | La muestra del dashboard tiene tres valores; exhibirlos en una sola fila o celda, sin crear 3 métricas nuevas. NDO usa únicamente el exceso. |
| `D10` | **Rotación de personal** | N.º de eventos, según definición oficial | Para la NDO, normalizar por exposición definida en §6. |

**Importante:** los nombres anteriores reproducen conceptualmente la captura. Sistemas deberá utilizar **IDs, unidades y denominadores reales** de la API/dashboard, no los títulos visuales como claves técnicas. Resolver el posible contraste de redacción de `D02`/`D03` con el contrato fuente antes de producción; no inventar estados ni complementar con una fórmula no aprobada.

#### 4.1.2 Estructura diurno/nocturno y PM14

Para cada indicador, presentar:

`INDICADOR | DIURNO: valor semanal · media por turno · PM14 | NOCTURNO: valor semanal · media por turno · PM14`

- En **reportes por turno**, mostrar exclusivamente el turno evaluado y su `PM14` del mismo tipo. Se admite mostrar el otro tipo **solo como referencia adicional claramente rotulada**, nunca atribuir eventos no cerrados al turno evaluado.
- En **semanal**, incluir **7 turnos diurnos y 7 nocturnos** cerrados, separados; `media por turno` es la media de los 7 del tipo; `PM14` es la media de los 14 turnos **anteriores al inicio del período comparado**, del mismo tipo, no el promedio de los turnos incluidos en la semana. Indicar explícitamente la ventana histórica usada.
- **Flujos aditivos** (`D04`, `D05`, `D08` y los que confirme SGI): total semanal = suma de eventos deduplicados de los siete turnos.
- **Recuentos de Puntos** (`D01` y posiblemente `D03`): sumar `Punto×turno` para el total de incidencias por turno; si se quiere el número de Puntos distintos de toda la semana, etiquetarlo por separado. No mezclar ambas unidades en una misma celda.
- **Estados/stock** (`D07`; potencialmente rotación y factor humano según el modelo): presentar valor al **último corte aplicable** y/o media de snapshots históricos claramente diferenciada; jamás sumar un incidente que permaneció abierto durante varios turnos como si fueran varios incidentes.
- **Índices/porcentajes** (`D02`, `D06`, y `D03` si es índice): usar regla de agregación del **mismo servicio SGI** o cociente de numerador/denominador del período si el contrato lo permite. **No sumarlos ni promediar porcentajes sin comprobar su base.**
- `D09` muestra sus tres componentes; agregar únicamente mediante el método documentado para cada componente.

#### 4.1.3 Relación con la fórmula NDO

Los **diez campos `D01…D10` son diez elementos de presentación**. Los **diez insumos `M01…M10` del algoritmo NDO v1.0** siguen siendo los definidos en §6 y se calculan desde hechos trazables. **No se introduce ni elimina ninguna penalización**. En particular, **M01 `Minutos de cobertura inefectiva` sigue calculándose internamente**, aunque no sea una de las diez tarjetas visibles. No asignar automáticamente `D02` (índice favorable/indefinido) a un castigo sin una definición validada.

**Reporte semanal nacional:** la nota semanal se calcula desde los hechos y exposiciones de los 14 turnos; no es la media de notas diarias. El ranking de compañías se recalcula de igual manera para cada compañía. Mantener las tres páginas solicitadas: resumen / cobertura / consignas. No agregar portada autónoma.

### Página 2 — Desglose de cobertura

Reproducir la matriz adjunta con las faltas ortográficas corregidas y mantener el orden de columnas:

| Compañía operativa | Faltos | Faltos (%) | Puestos sin cobertura | Puestos sin cobertura (%) | Puestos con faltos relevados | Puestos con faltos relevados (%) | Tiempo promedio de relevo de faltos | Tiempo máximo | Tiempo mínimo |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Rumiñahui | — | — | — | — | — | — | — | — | — |
| Lautaro | — | — | — | — | — | — | — | — | — |
| Galvarino | — | — | — | — | — | — | — | — | — |
| Yupanqui | — | — | — | — | — | — | — | — | — |
| Urraca | — | — | — | — | — | — | — | — | — |
| Huayna Cápac | — | — | — | — | — | — | — | — | — |
| Guaicapuro | — | — | — | — | — | — | — | — | — |

**Ámbito:** la matriz nacional muestra las **siete** compañías y puede incluir fila **TOTAL NACIONAL**. En el PDF individual se muestra **una fila de la propia compañía**, con tipografía y espaciamiento adaptados; **ninguna otra compañía**.

**Definiciones recomendadas para implementación** (salvo aclaraciones consignadas en §13):

- `Faltos` (D04 y M04): personas-turno distintas con ausencia efectiva confirmada en Consola (incidente FINALIZADO en modo EFECTIVO). Misma regla que la tarjeta del Dashboard `/api/dashboard/confirmed-absences`.
- `Faltos (%) = 100 × faltos / agentes-turno programados`, donde agentes-turno programados = asignaciones de planes PUBLICADOS o CERRADOS de turnos requeridos ya iniciados, más las ausencias de Consola de esos turnos. Sin agentes-turno el valor es N/A; con agentes-turno y sin faltos es 0 real.
- `Puestos sin cobertura`: Puestos **distintos** con algún intervalo sin cobertura efectiva durante el período. No son Puntos. Si interesa el impacto, conservar adicionalmente `minutos-Puesto descubiertos` como M01 de resumen.
- `Puestos sin cobertura (%) = 100 × puestos_distintos_descubiertos / puestos_distintos_con_cobertura_exigible`.
- `Puestos con faltos relevados`: Puestos distintos afectados por una ausencia y efectivamente cubiertos con un reemplazo durante el período. **Un relevo registrado no implica cobertura continua; el intervalo descubierto sigue computando.**
- `Puestos con faltos relevados (%) = 100 × puestos_distintos_con_falto_relevado / puestos_distintos_con_cobertura_exigible` (denominador propuesto: Puestos obligatorios activos; §13 pide confirmación).
- `Tiempo de relevo de faltos` (TPR de faltos, misma regla que el Dashboard `/api/dashboard/confirmed-absences`): promedio en **minutos** de **todos los faltos del período**, resueltos y abiertos. Cada falto abre en **T−10** antes del inicio del turno. Un falto resuelto cuenta hasta la ejecución del relevo del reemplazo (`executed_at`). Un falto abierto cuenta hasta el **corte = min(ahora, fin de la ventana)**. Un relevo ejecutado después del fin de la ventana no resuelve un falto de esa ventana. Guardar ambos hitos; asignación administrativa de reemplazo no equivale a cobertura.
- `Tiempo promedio`, `máximo`, `mínimo` de **relevos** (Puestos): estadísticos en **minutos**, calculados solo sobre casos **realmente relevados**. Puestos todavía descubiertos quedan fuera de la media/min/máx y se reflejan obligatoriamente en `Puestos sin cobertura` y M01. **Excepción:** el tiempo de relevo de faltos incluye los abiertos, según la definición anterior.
- Sin faltos en el período: mostrar `— / Sin casos`, no `0 minutos`. Si hay faltos pero todos abiertos, el valor se muestra con el corte y el número de abiertos.
- Filas totales: recomputar porcentajes desde **numeradores y denominadores agregados**; NO promediar porcentajes de compañías ni los promedios de tiempo sin ponderarlos por número de eventos.

**Nota semántica:** la NDO usa M02 **Puntos sin cobertura** y M03 **Puntos con cobertura no idónea**. Esta matriz usa **Puestos sin cobertura** y **Puestos con faltos relevados**. Sistemas debe mantener **cuatro campos distintos** y sus respectivas relaciones `Punto → Puesto`.

### Página 3 — Desglose de consignas

Reproducir los grupos del segundo adjunto, corrigiendo tildes y abreviaturas:

| Compañía operativa | Consignas proyectadas | Consignas no ejecutadas | No ejecutadas (%) | Consignas ejecutadas | Ejecutadas (%) | Evaluadas por VISINT | Evaluadas VISINT (%) | Rechazadas por VISINT | Rechazadas VISINT (%) | Evaluadas por COMANDO | Evaluadas COMANDO (%) | Rechazadas por COMANDO | Rechazadas COMANDO (%) | Sanciones SGI | Sanciones SGI (%) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Rumiñahui | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |
| Lautaro | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |
| Galvarino | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |
| Yupanqui | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |
| Urraca | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |
| Huayna Cápac | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |
| Guaicapuro | — | — | — | — | — | — | — | — | — | — | — | — | — | — | — |

**Grupos visuales exactos:**

1. `Compañía operativa` (primera columna fija)
2. `Ejecución de consignas`: proyectadas, no ejecutadas, %, ejecutadas, %.
3. `Evaluación de consignas`: evaluadas VISINT, %, rechazadas VISINT, %, evaluadas COMANDO, %, rechazadas COMANDO, %.
4. `Sanciones SGI`: cantidad, %.

**La tabla original tiene muchas columnas:** en un PDF A4 vertical **no** reducir texto hasta hacerlo ilegible. Implementar página 3 con **dos bloques verticales alineados por compañía** (`Ejecución` arriba; `Evaluación + Sanciones` abajo) si no cabe horizontalmente. Los campos y su orden lógico siguen siendo los mismos, y la página continúa siendo una sola. Prohibido omitir columnas para hacerlas caber.

**Reglas funcionales de los porcentajes — fórmula confirmada por Dirección el 15-nov-2026:**

| Campo | Fórmula obligatoria |
|---|---|
| `No ejecutadas (%)` | `100 × consignas_no_ejecutadas / consignas_proyectadas` |
| `Ejecutadas (%)` | `100 × consignas_ejecutadas / consignas_proyectadas` |
| **`Evaluadas VISINT (%)`** | **`100 × consignas_evaluadas_por_VISINT / consignas_ejecutadas`** |
| `Rechazadas VISINT (%)` | `100 × consignas_rechazadas_por_VISINT / consignas_evaluadas_por_VISINT` |
| **`Evaluadas COMANDO (%)`** | **`100 × consignas_evaluadas_por_COMANDO / consignas_rechazadas_por_VISINT`** |
| `Rechazadas COMANDO (%)` | `100 × consignas_rechazadas_por_COMANDO / consignas_evaluadas_por_COMANDO` |
| **`Sanciones SGI (%)`** | **`100 × sanciones_SGI / consignas_rechazadas_por_COMANDO`** |

**Estas tres relaciones sustituyen las definiciones v2.0:** VISINT / ejecutadas; COMANDO / rechazadas VISINT; sanciones / rechazadas COMANDO. No utilizar como denominador `elegibles_VISINT`, `elegibles_COMANDO` ni consignas proyectadas para dichos tres porcentajes.

**Base contable y conciliación por compañía / turno / semana:**

1. `Consignas proyectadas`: instancias exigibles dentro del período; deduplicar por ID de instancia y vigencia de consignas, no por nombre de protocolo. Excluir solo cancelaciones válidas y trazables conforme a regla funcional de SER/CNS.
2. `Ejecutadas`: instancias con evidencia válida de ejecución conforme a criterio aprobado. `No ejecutadas = proyectadas − ejecutadas` (sin doble clasificación). La condición de ejecución tardía debe resolverse en el criterio de aceptación; registrar el atraso aparte.
3. `Evaluadas VISINT`: número de **instancias ejecutadas** que tienen decisión VISINT concluida y aplicable (`PASS` o `FAIL`, sujeto al contrato); el porcentaje usa **todas las ejecutadas** aunque algunas no sean evaluables por VISINT, como indicó Dirección. Los `ERROR` técnicos y estados pendientes deben quedar separados, sin contarlos como rechazo.
4. `Rechazadas VISINT`: subconjunto de evaluadas VISINT con resultado `FAIL`/rechazo definitivo. Una instancia puede tener reintentos técnicos, pero un único resultado final de negocio por versión de evaluación.
5. `Evaluadas COMANDO`: número de instancias **rechazadas por VISINT** con evaluación manual de COMANDO concluida. No sumar revisiones duplicadas de una misma instancia.
6. `Rechazadas COMANDO`: subconjunto de evaluadas COMANDO que COMANDO vuelve a rechazar tras revisión.
7. `Sanciones SGI`: **número de sanciones válidas emitidas**, vinculadas a rechazos definitivos de COMANDO del período. **El numerador es la cantidad de sanciones**, no necesariamente el número de consignas distintas sancionadas, tal como indicó la fórmula. No sustituirlo ni limitar arbitrariamente el porcentaje al 100 %.
8. Reglas de consistencia esperadas: `0 ≤ rechazadas_COMANDO ≤ evaluadas_COMANDO ≤ rechazadas_VISINT ≤ evaluadas_VISINT ≤ ejecutadas ≤ proyectadas`. La relación `sanciones_SGI ≤ rechazadas_COMANDO` **depende de si el negocio permite varias sanciones por rechazo**: si se requiere máximo una, validar esa restricción en el origen; si pueden existir múltiples, la tasa podrá superar 100 % y deberá quedar señalizada, **nunca recortada**.
9. Si el denominador de cualquier porcentaje es **0**, mostrar `N/A` y conservar los conteos/denominador. Un porcentaje `N/A` no significa incumplimiento ni cumplimiento cero.
10. Calcular **TOTAL NACIONAL** desde la suma de numeradores y denominadores deduplicados; no promediar porcentajes de compañías. Aplicar la misma regla para el semanal y filtrar por estados **al corte** para impedir que revisiones posteriores reescriban el snapshot.

**Ejemplo aritmético para UAT (no datos reales):** 100 consignas ejecutadas, 80 evaluadas VISINT, 20 rechazadas VISINT, 15 evaluadas COMANDO, 6 rechazadas COMANDO y 3 sanciones SGI → **VISINT 80 %, COMANDO 75 %, Sanciones SGI 50 %**. Las tasas de rechazo serían VISINT 25 % y COMANDO 40 %.

**Aclaración de alcance:** estas fórmulas pertenecen al **desglose de consignas de la página 3**. No deben reutilizarse sin validación para interpretar el indicador `D06` del dashboard, porque la captura muestra 99,1 % bajo el título "Incumplimiento de consignas" y su contrato todavía no se ha verificado.

## 5. PM14 — promedios móviles por tipo de turno

Para una **métrica cuantitativa por turno** `m`, ámbito `a`, tipo `s ∈ {DAY,NIGHT}` y turno objetivo `t`:

\[
PM14_{m,a,s}(t)=\frac{1}{14}\sum_{k=1}^{14} m_{a,s}(t-k)
\]

- Excluir **el turno evaluado** y cualquier evento de un turno no cerrado.
- No mezclar tipos; comparar diurnos únicamente con 14 diurnos anteriores y nocturnos con 14 nocturnos anteriores.
- Comparación semanal: una **misma línea base previa al inicio de la semana** por tipo y ámbito, para evaluar los siete turnos de la semana frente a los 14 precedentes de ese tipo; evitar una PM14 móvil diferente en cada una de las siete filas del resumen.
- Recuentos: media histórica por turno con una decimal; duraciones: minutos. Para indicadores de **stock, porcentaje o índices**, utilizar 14 snapshots por turno y la regla específica del indicador (media de snapshots o agregación ponderada desde hechos y exposiciones); nunca sumar porcentajes ni índices.
- Si no existen 14 turnos comparables **válidos**, mostrar `PM14: ND (n/14)`; una eventual media provisional debe etiquetarse como tal, no como PM14 oficial.
- Las métricas `D02`, `D03` y `D06` deben conservar sus unidades SGI; no aplicar transformaciones por conveniencia estética.
- No comparar el `total semanal` de 7 turnos directamente con el PM14 **por turno**; imprimir `MEDIA POR TURNO` junto a `PM14 POR TURNO`.

## 6. NDO — fórmula exacta conservada de v1.0

### 6.1 Ecuación

Sea `x_i` el número absoluto de desviaciones, `d_i` la base de exposición, `r_i = x_i / d_i`, `t_i` el umbral de saturación y `w_i` el peso máximo. Para diez dimensiones:

\[
r_i=\frac{x_i}{d_i}
\qquad
P_i=w_i\min\left(1,\sqrt{\frac{r_i}{t_i}}\right)
\]

\[
NDO_{base}=\max\left(0,100-\sum_{i=1}^{10} P_i\right)
\]

Si no aplica un tope adicional, su valor es 100. Tras aplicar límites:

\[
\boxed{NDO=\min\left(NDO_{base},T_{diversidad},T_{incidente},T_{cobertura}\right)}
\]

**Las tres reglas de tope se conservan sin cambios:**

- Si **tres o más métricas** presentan desviaciones (`x_i > 0`): `T_diversidad = 89`, si no `100`.
- Si hay **al menos un incidente crítico abierto** (`M07 > 0`): `T_incidente = 79`, si no `100`.
- Si **un Puesto crítico** permanece **sin cobertura durante al menos 15 minutos consecutivos**: `T_cobertura = 69`, si no `100`.

La raíz cuadrada penaliza intensamente **incluso las primeras desviaciones**; superar 90 debe ser excepcional. **Redondear al final** a una cifra decimal (HALF_UP). No redondear penalizaciones intermedias. Si se acumulan varios topes, domina el más restrictivo.

### 6.2 Diccionario, pesos y umbrales — sin cambios

| ID | Indicador NDO | `w_i` máximo | Exposición `d_i` | Umbral `t_i` |
|---|---|---:|---|---:|
| M01 | Minutos de cobertura inefectiva | **20** | Minutos-Puesto obligatorios programados | **0,002** (0,20 %) |
| M02 | Puntos sin cobertura | **12** | Puntos con Puestos obligatorios activos en el período | **0,02** (2 %) |
| M03 | Puntos con cobertura no idónea | **8** | Puntos con Puestos obligatorios activos en el período | **0,03** (3 %) |
| M04 | Faltos registrados | **10** | Asignaciones persona-turno programadas | **0,03** (3 %) |
| M05 | Relevos tardíos | **8** | Relevos exigibles programados | **0,04** (4 %) |
| M06 | Consignas incumplidas | **10** | Consignas / hitos exigibles con vencimiento en el período | **0,03** (3 %) |
| M07 | Incidentes críticos abiertos | **10** | Puntos activos al corte | **0,005** (0,5 %) |
| M08 | Rutas de supervisión incumplidas | **8** | Rutas de supervisión exigibles | **0,05** (5 %) |
| M09 | Exceso de factor humano | **7** | Dotación autorizada en persona-turnos | **0,05** (5 %) |
| M10 | Eventos de rotación de personal | **7** | Promedio de colaboradores asignados en el período | **0,03** (3 %) |
| **TOTAL** | | **100** | | |

**Diferencias de granularidad obligatorias:**

- M02 y M03 cuentan **Puntos distintos**, mientras que la matriz de cobertura de página 2 cuenta **Puestos distintos**. Un Punto puede contener múltiples Puestos.
- M05 cuenta **relevos tardíos**; la matriz página 2 muestra **puestos con faltos relevados**, que son conceptos distintos.
- M07 es un **estado al corte**, no la suma de snapshots de incidentes abiertos de todos los turnos.
- M06 es el **incumplimiento de obligaciones**: evitar equipararlo indiscriminadamente a los rechazos VISINT/COMANDO; un rechazo puede tener su propia regla de validez y deben evitarse duplicados de instancia.

### 6.2.1 Trazabilidad entre el dashboard visible y la NDO (sin cambio de fórmula)

| Indicador visible página 1 | Insumo NDO v1.0 | Regla |
|---|---|---|
| `D01 Puntos sin cobertura` | `M02 Puntos sin cobertura` | Mismo concepto solo tras conciliar código de Punto y período. |
| `D02 Índice de Desempeño / cobertura idónea` | **Sin correspondencia directa confirmada** | `M03` mide compatibilidad (IC), no desempeño: no usar `M03` como insumo de `D02`. Porcentaje mostrado; **no** convertir `100 %` automáticamente en una penalización. |
| `D03 Puntos sin cobertura no idónea / Compatibilidad` | `M03 Puntos con cobertura no idónea` **provisional** | D03 y M03 usan la misma regla que la cobertura idónea por compatibilidad del Dashboard: población de Puestos sin cobertura, IC vigente al relevo (sin IC guardado = 0, insuficiente), unidad Puntos (un punto cuenta si algún puesto suyo es incumplido). Confirmar granularidad y denominador con Sistemas. |
| `D04 Faltos registrados` | `M04` | Ambos usan la regla de la tarjeta de Faltos del Dashboard: personas-turno con ausencia efectiva confirmada en Consola / agentes-turno programados. D04 es el recuento; M04 es el par x/d. |
| `D05 Relevos tardíos` | `M05` | Diferenciar de relevos completados y tiempos en página 2. |
| `D06 Incumplimiento de consignas` | `M06 Consignas incumplidas` **provisional** | `M06` debe calcularse desde instancias incumplidas/exigibles. **No asumir** que el 99,1 % de la captura es la tasa de incumplimiento. |
| `D07 Incidentes críticos abiertos` | `M07` | Estado a fecha de corte; no sumar stocks. |
| `D08 Incumplimiento de ruta de supervisión` | `M08` | Rutas incumplidas / exigibles. |
| `D09 Factor hombre` | `M09 Exceso` | Solo el subcampo `Exceso`; FHT y Disponible son contexto de presentación. |
| `D10 Rotación de personal` | `M10` | Confirmar unidad de evento y personal expuesto. |
| **Sin tarjeta visible** | `M01 Minutos de cobertura inefectiva` | Calcular internamente de intervalos descubiertos y minutos-Puesto exigibles; no imprimirlo como **undécima tarjeta**. |

**Control de consistencia obligatorio:** `D01…D10` = **10 métricas visibles**; `M01…M10` = **10 dimensiones del cálculo NDO**. La coincidencia de cantidad no implica identidad uno a uno. El NDO vigente utiliza **los mismos pesos 20/12/8/10/8/10/10/8/7/7**, los mismos umbrales y topes 89/79/69. Si el contrato real del dashboard muestra que alguno de estos conceptos corresponde a otra dimensión, generar **propuesta de cambio versionada**, no alterar silenciosamente `NDO-v1.0`.

### 6.3 Clasificación editorial

`>90 Excepcional` · `80–90 Sólido` · `70–<80 Aceptable` · `<70 Crítico`. Con una decimal, notas entre 90,1 y 100 son excepcionales. En los PDF **no exponer fórmula, pesos ni topes**.

### 6.4 Reglas para NDO nacional y semanal

- **Nacional:** calcular NDO desde **hechos/numeradores y exposiciones agregadas**, nunca promedio simple de las siete notas de compañía.
- **Semana:** recalcular desde la **exposición real de los 14 turnos completos (7 diurnos + 7 nocturnos)**. **No promediar** las notas de turno. Los eventos de stock (M07) se calculan al último corte, sin sumar 14 veces un incidente abierto.
- Calcular independientemente las siete NDO individuales sobre el mismo período y ordenar ranking de mejor a peor.
- **Empates:** menor tasa M01, luego menor número de incidentes críticos abiertos M07, luego nombre ascendente.
- Si `d_i = 0` por ausencia **formal y documentada** de obligación: dimensión `NO APLICA`, `P_i=0`. Si falta una integración, fuente o denominador exigible: **NDO = ND / NO EVALUABLE**, y reporte `INCOMPLETO`; nunca suplantar datos faltantes por cero.
- Calcular y conservar: `x_i`, `d_i`, `r_i`, `t_i`, `w_i`, `P_i`, activación de topes, NDO base, NDO final, versión del algoritmo y evidencia fuente.
- **Atención analítica:** para la semana, una tasa con numerador de Puntos únicos afectados durante 7 días y denominador de Puntos únicos activos **no es** la misma exposición que un único turno. Se mantiene exactamente la metodología v1.0, pero su calibración debe probarse en UAT para evitar que un período largo quede artificialmente penalizado. No cambiar pesos/umbrales sin aprobación formal y nueva versión.

## 7. Ranking de compañías

El ranking de la página 1 **nacional** será:

`Posición | Compañía operativa | NDO/100 | Clasificación`

- Orden NDO **descendente**.
- Incluir las siete compañías, con `ND` al final si falta integridad (no adjudicar puntuación 0).
- El reporte individual de compañía muestra su **nota propia** y comparativa histórica, pero **no** expone el ranking ni los datos de otras compañías.
- Para `REP-S-NAC` el ranking corresponde a la **NDO semanal recalculada**, no la media aritmética de NDO por turno.
- **Nunca** utilizar las notas ficticias de los modelos gráficos anteriores como datos productivos.

## 8. Permisos y biblioteca de reportes

| Perfil | Nacional por turno | Individual compañía por turno | Nacional semanal |
|---|:---:|:---:|:---:|
| Presidencia | Sí | Todas | Sí |
| Gerencia General | Sí | Todas | Sí |
| Director Nacional de Operaciones | Sí | Todas | Sí |
| Coordinador de Compañía | No | **Solo su compañía** | No |
| Gerencia Comercial / Asistente Comercial | No | No | No* |

`*` En el nuevo alcance **no se generan informes individuales de cliente**; los permisos comerciales previamente definidos permanecen como requisito de una extensión futura **si** se confirma su reintroducción.

- Resolución de permisos desde CORE/IDENT, relación organizacional vigente y compañía del usuario; no hardcodear personas ni confiar en parámetros de URL.
- Filtrar listado, previsualización, descarga, versiones históricas y búsquedas en **backend**.
- Cada PDF por compañía incluye **exclusivamente** su operación. El nacional consolida siete compañías sin incluir Kaibil.
- Pestañas `Por Turno` y `Semanal`; filtros disponibles por rol: fecha, tipo de turno, período, ámbito, compañía, estado, versión. El usuario no genera PDF manualmente: **descarga el snapshot ya producido**.

## 9. Modelo de datos y generación

### 9.1 Flujo

`Scheduler (07:50/19:50) → Cierre del turno → Extracción de eventos y obligaciones → Validación → Agregación nacional + por compañía → NDO + PM14 + ranking → Render PDF v2.1 → Almacenamiento privado versionado → Índice de Reportería Ad-Hoc`.

Para el lunes 07:50: `cierre nocturno domingo→lunes → reportes diarios nocturnos completos → consolidación semanal lunes→domingo → NDO semanal y ranking → 1 PDF REP-S-NAC`. Puede paralelizarse la preparación del snapshot, pero **no publicar la semana antes del último nocturno**.

### 9.2 Fuentes y trazabilidad

| Fuente | Datos mínimos |
|---|---|
| SGI TER / SER | País, Compañía, Cliente, Punto, Puesto, turnos, obligaciones, criticidad |
| SGI ASI / Operador | Asignaciones, ausencias, cobertura real, asignación y llegada de reemplazos, relevos |
| SGI CNS / SER / Operador | Instancias proyectadas, ejecuciones, evidencia y asociaciones a sanciones; no presuponer en qué servicio reside el registro maestro de sanción |
| VISINT | Resultado definitivo y estado PASS/FAIL/ERROR, timestamps e identidad de consigna |
| SGI Comando / Consola | Evaluaciones manuales de consignas, revisiones, estados y rechazo definitivo |
| Servicio Dashboard SGI: Comando | IDs de las diez tarjetas, versiones, índices originales (`D02`, `D03`, `D06`), unidades, agregados y definiciones vigentes |
| SGI Sanciones (SoR por confirmar) | Sanciones SGI emitidas, vigencia, estado definitivo, ID del rechazo COMANDO e identidad de consigna |
| SGI COO / Supervisiones | Rutas exigibles, visitas completas, incumplimientos |
| SGI NOV | Incidentes críticos vigentes, estado y fecha de apertura/cierre |
| SIC RRHH / CORE / IDENT | Dotación autorizada, aptitud/ habilitaciones, rotación, pertenencia organizacional, permisos |

**Cada cifra y cada índice fuente** se justifica por referencias `source_event_id`, `shift_id`, compañía, Punto/Puesto, instancia y periodo. Guardar agregados con snapshot inmutable, fecha/corte, versión, denominadores, método de deduplicación y `sha256` de PDF. No modificar documentos históricos; corrección → versión nueva (`REEMPLAZADO` anterior).

### 9.3 Metadatos mínimos

```json
{
  "report_code": "REP-T-NAC | REP-T-CIA | REP-S-NAC",
  "country_code": "EC",
  "scope": "NATIONAL | COMPANY",
  "company_id": "uuid-o-null",
  "shift_type": "DAY | NIGHT | WEEK",
  "operational_date": "YYYY-MM-DD",
  "period_start": "ISO-8601 con offset",
  "period_end": "ISO-8601 con offset",
  "scheduled_at": "ISO-8601 con offset",
  "data_cutoff_at": "ISO-8601 con offset",
  "generated_at": "ISO-8601 con offset",
  "report_version": 1,
  "ndo_version": "NDO-v1.0",
  "template_version": "SGI-REP-001-v2.1",
  "status": "PENDING | GENERATING | AVAILABLE | INCOMPLETE | FAILED | REPLACED",
  "ndo": null,
  "calculation_snapshot_id": "uuid",
  "pdf_sha256": "sha256"
}
```

## 10. Requisitos gráficos y de calidad

- **A4 vertical**, 3 páginas por reporte; cabecera editorial integrada en página 1 (sin portada adicional).
- Marca nacional: **logo Cajamarca**. Marca compañía: **logo Cajamarca + logo compañía**.
- Uso de tipografía legible a impresión normal y al zoom, tablas vectoriales, líneas suaves, números alineados; no rasterizar páginas.
- Logo almacenado en repositorio de activos corporativos con versión; no redibujarlo por aproximación.
- Diferenciar porcentajes/índices de recuentos por nombre, unidad y denominador; reportar unidad `minutos` para demoras y conservar en la página 1 exactamente `D01…D10` del dashboard.
- `D02` y `D06` permanecen porcentajes/índices originales de SGI: sus etiquetas y dirección favorable/adversa se validan antes de aprobar producción. No forzarlos a números negativos sin una regla formal.
- Desglose consignas en **dos bandas verticales** en página 3 si la tabla de 16 columnas no es legible horizontalmente; **no eliminar columnas**.
- Incluir leyenda breve `PM14: promedio de los 14 turnos anteriores comparables`, símbolos `—`: sin casos y `ND`: falta de información.
- Si faltan datos, mostrar motivo y marcar informe incompleto. PDF con datos simulados únicamente en entornos de demostración y marca de agua `DATOS SIMULADOS`.

## 11. Criterios de aceptación UAT obligatorios

1. **Calendario:** lunes 07:50, primero cerrar y publicar el nocturno domingo→lunes; después generar el semanal de lunes→domingo (7 diurnos + 7 nocturnos), sin incluir el nuevo lunes diurno.
2. Diariamente 07:50: 8 PDFs del nocturno (1 nacional + 7 compañía); 19:50: 8 PDFs del diurno.
3. Cada PDF mantiene **exactamente 3 páginas**: 1) NDO + diez tarjetas SGI + PM14 + ranking (solo nacional); 2) matriz de cobertura; 3) matriz de consignas.
4. La página 1 muestra **exactamente `D01…D10` del dashboard del 15-nov-2026**; no `M01…M10` sustituidos por conveniencia. `Experiencia del cliente` e `Índice de riesgo operacional` no aparecen.
5. La segunda tarjeta `D02` y la sexta `D06` muestran su porcentaje/índice oficial SGI sin convertirlo ni invertirlo sin definición de negocio. `D09` presenta FHT, Disponible y Exceso en una sola métrica.
6. El semanal muestra 7 turnos por tipo y separa `SEM. / MEDIA POR TURNO / PM14 POR TURNO`, con semántica explícita para stocks e índices; no suma incidentes abiertos repetidos, porcentajes ni índices.
7. La nota NDO conserva **el algoritmo NDO-v1.0**: 10 insumos `M01…M10`, pesos, umbrales, raíz cuadrada, topes 89/79/69 y redondeo final; `M01` se calcula aunque no sea tarjeta visible.
8. El ranking nacional contiene las **siete compañías** ordenadas por NDO recalculada para el ámbito; Kaibil no participa. El PDF de compañía no expone compañías ajenas.
9. El nacional lleva logo Cajamarca; el de compañía, logo corporativo y logo particular. Cabecera integrada en página 1 sin portada extra, A4 vertical y contenido vectorial.
10. La página 2 mantiene todas las columnas de Cobertura, separa Puntos de Puestos, diferencia falta, descubrimiento y relevo efectivo, y muestra tiempos promedio/máx/mín en **minutos**.
11. Página 3 conserva las dos bandas (Ejecución / Evaluación-Sanciones), todas las columnas y una sola fila por compañía más total nacional.
12. **VISINT (%) = `evaluadas_VISINT / ejecutadas × 100`**, incluso si algunas ejecutadas no son evaluables.
13. **COMANDO (%) = `evaluadas_COMANDO / rechazadas_VISINT × 100`**, sin usar consignas proyectadas ni elegibles como denominador.
14. **Sanciones SGI (%) = `número_sanciones_SGI / rechazadas_COMANDO × 100`**, sin sustituir sanciones por consignas sancionadas ni aplicar límite artificial de 100 %.
15. Los rechazos VISINT/COMANDO se miden respecto de las evaluadas en su respectivo nivel. Denominador cero => `N/A`.
16. `VISINT ERROR` no es rechazo `FAIL` ni aprobación; resultados duplicados/reprocesos no duplican una consigna en los totales.
17. Probar dataset `ejecutadas=100, eval_VISINT=80, rech_VISINT=20, eval_COMANDO=15, rech_COMANDO=6, sanciones=3`: tasas **80 %, 75 %, 50 %** respectivamente; rechazos **25 % y 40 %**.
18. Totales nacionales y porcentajes se recalculan desde numeradores/denominadores agregados, nunca media simple de porcentajes de compañías.
19. Los PM14 excluyen turno actual y separan tipos; con menos de 14 comparables válidos marcar `ND (n/14)`.
20. NDO nacional y semanal se calculan desde hechos y exposición; nunca promedio de notas de turnos/compañías.
21. Reportes incompletos, sin exposición o sin relevos finalizados no generan falsos ceros ni notas 100. Fallos de sincronización y fuente se reportan y auditan.
22. Coordinador no puede listar, previsualizar, descargar ni adivinar URLs de informes de otra compañía; permisos aplicados en backend.
23. Idempotencia, reintentos, estados y versionado inmutable de PDF; todo corte mantiene huella hash y snapshot de evidencias.
24. Los modelos de ejemplo usan marca `DATOS SIMULADOS`; los hechos simulados jamás se incorporan a producción.

## 12. Decisiones aprobadas, interpretaciones y límites de alcance

**Confirmado por Dirección:**

- Las diez métricas visibles de página 1 se toman del dashboard oficial SGI: Comando del 15-nov-2026. Las otras dos tarjetas del dashboard no forman parte de la lista solicitada.
- La columna `Evaluadas VISINT (%)` divide por consignas **ejecutadas**.
- La columna `Evaluadas COMANDO (%)` divide por **rechazadas VISINT**.
- La columna `Sanciones SGI (%)` divide el **número de sanciones** por **rechazadas COMANDO**.
- Se conserva la **fórmula NDO anterior**, con la misma severidad. Su ecuación completa aparece solo en esta especificación, no en el PDF del Directorio.
- La producción semanal se dispara **lunes 07:50**, subordinada al cierre del nocturno domingo→lunes.
- Reportes diarios nacionales y 7 por compañía por turno; matriz de permisos ya aprobada.

**Interpretaciones de implementación (no nuevas decisiones de negocio):**

- Para los índices/porcentajes, PM14 y consolidación semanal se ajustan a la unidad real de la API; no confundir stocks, flujos, índices ni tasas.
- El alcance de este paquete mantiene solo `REP-S-NAC` semanal; los informes semanales adicionales por compañía y por cliente de v1.0 permanecen **pendientes de reconfirmación**, no se descartan como política corporativa.
- Si el campo del dashboard `D02` o `D03` tiene nombre/semántica distinta en código, la fuente técnica es el **contrato SGI** y el cambio debe documentarse con aprobación.
- La sección de cobertura conserva los denominadores propuestos de v2.0 mientras se comprueba su contrato real.

## 13. Confirmaciones funcionales necesarias antes de UAT final

Estas cuestiones no invalidan las fórmulas **ya confirmadas** ni autorizan a Sistemas/IA a inventar respuestas. Desarrollar con interfaces y estados configurables donde corresponda, pero **no dar conformidad productiva** a campos ambiguos hasta resolverlos:

1. **D02 y D03**: confirmar IDs, títulos y **semántica exacta** de los indicadores de idoneidad/desempeño y compatibilidad del dashboard, unidad, dirección favorable y algoritmo de agregación por turno/semana.
2. **D06**: el dashboard muestra `99,1 %` como "Incumplimiento de consignas". Confirmar si es tasa de cumplimiento, incumplimiento o índice compuesto. No asumir ni invertir `99,1 %` en `0,9 %` sin evidencia de contrato. Precisar cómo lo relaciona SGI con `M06` de la NDO.
3. **NDO v1.0 vs indicadores SGI:** confirmar mapeo exacto de `D03→M03` y `D06→M06`; conservar M01 minutos-Puesto descubiertos como insumo interno. Registrar cualquier incongruencia en una propuesta de cambio **sin alterar algoritmo**.
4. **Alcance semanal adicional:** confirmar en una decisión separada si se reactivarán semanales por compañía y por cliente; esta versión solo programa el semanal nacional, como v2.0.
5. **`Puestos con faltos relevados (%)`:** confirmar si el denominador debe ser todos los Puestos exigibles o solo los afectados por faltos. La base propuesta v2.0 es todos los Puestos exigibles.
6. **Tiempo de relevo:** confirmar el hito inicial exacto para el indicador oficial: hora programada de entrada, inicio del descubrimiento o detección de la ausencia. Conservar los tres timestamps si existen.
7. **Consignas ejecutadas fuera de plazo:** confirmar si cuentan como ejecutadas con atraso o como no ejecutadas para cierre. Conservar trazabilidad de ambos estados.
8. **Sanciones:** confirmar cardinalidad (una o varias sanciones por rechazo definitivo COMANDO), estados administrativos que hacen válida una sanción y el SoR del registro. La **fórmula del % ya está definida** y no queda pendiente.
9. **VISINT/COMANDO:** confirmar tratamiento de evaluaciones revisadas/repetidas, reversión de decisiones y estados de `ERROR`, para tomar únicamente decisión definitiva al corte.
10. **Cierre y sincronización:** validar horas operativas y tolerancias para publicar PDFs a 07:50/19:50 sin eventos pendientes. Si aún no se ha cerrado el turno, informe `INCOMPLETO` y reintento, sin generar números falsos.
11. **Logos de las compañías:** registro oficial, identificadores, permisos de uso y fallbacks autorizados.

**Regla de gobernanza:** ante campos no confirmados, usar los valores oficiales de SGI identificados por ID, registrar la incertidumbre y bloquear publicación definitiva de cálculos que dependan de dicha semántica. No inventar conversiones, tasas o umbrales en IA/Sistemas.

## 14. Registro de cambios v2.0 → v2.1

- **Nuevo:** página 1 reproducirá exactamente las **10 primeras métricas SGI** de la captura del 15-nov-2026, con resumen diurno/nocturno y PM14, no la lista de dimensiones NDO.
- **Se conserva:** NDO v1.0 íntegro, ranking de 7 compañías, calendario diario y semanal, permisos, formato editorial y matrices de cobertura/consignas.
- **Cambiado (aprobado):** denominadores `VISINT = evaluadas / ejecutadas`, `COMANDO = evaluadas / rechazadas VISINT`, `Sanciones = sanciones / rechazadas COMANDO`.
- **Se corrigió:** estado de `N/A` para denominador cero, regla de rechazo relativo a evaluadas, separación de índices SGI frente a tasas derivadas, y trazabilidad D01…D10 ↔ M01…M10.
- **Pendiente explícito:** interpretación de tarjetas `D02` y `D06`, mapeo de `D03`/`D06` a NDO, y cuestiones funcionales enumeradas en §13.

---

**Fin — `SGI-REP-001 v2.1` — métricas oficiales SGI y porcentajes VISINT/COMANDO/Sanciones actualizados; cierre semanal lunes 07:50.**
