/**
 * Tiempos de comportamiento con nombre (CAJ-STD-UI-001 §14.2, regla 3).
 *
 * Fuera de este archivo, `setTimeout` y `setInterval` no reciben un número literal
 * (lo comprueba el test estructural). Las duraciones visuales (transiciones y
 * animaciones) no van aquí: son tokens de `tokens.css`.
 */

/** Recalcular el corte de planificación al cambiar el día de Ecuador. */
export const ASSIGNMENTS_DAY_CHECK_MS = 30_000
/** Toast de éxito o información sin enlace ni acción: se cierra a los 5 s (§5.15). */
export const TOAST_AUTO_CLOSE_MS = 5_000

/** Espera de la búsqueda al escribir (§5.11). */
export const SEARCH_DEBOUNCE_MS = 250

/** Carga larga: pasado este tiempo se dice qué se espera y se ofrece cancelar (§5.19). */
export const LONG_LOAD_MS = 10_000

/** Aviso de sesión: 2 min antes del vencimiento (§9 `SESSION_EXPIRING`, §10.12). */
export const SESSION_WARNING_MS = 2 * 60 * 1000

/** Paso de la cuenta regresiva del aviso de sesión. */
export const SESSION_COUNTDOWN_TICK_MS = 1_000

/**
 * Respaldo del desmontaje tras una transición de salida: algo mayor que
 * `--cj-duration-slow` (240 ms), por si `transitionend` no llega (§3.9).
 */
export const TRANSITION_FALLBACK_MS = 400

/** Espera antes de mostrar un tooltip con el puntero (con el foco se muestra enseguida). */
export const TOOLTIP_SHOW_DELAY_MS = 300

/** Margen para pasar el puntero del disparador al tooltip sin que se cierre (§5.16, WCAG 1.4.13). */
export const TOOLTIP_HIDE_GRACE_MS = 150

/** Pausa para reiniciar una región viva y que el lector repita un mismo anuncio. */
export const LIVE_REGION_RESET_MS = 60

/** Duración del aviso «Copiado» junto al código de soporte. */
export const COPY_FEEDBACK_MS = 2_000

/** Segundos restantes del aviso de sesión que se anuncian al lector (UI_SPEC §2.7). */
export const SESSION_ANNOUNCE_AT_S: ReadonlyArray<number> = [30, 10]

/** Como máximo un aviso de actividad por pestaña en este lapso (coordinación entre pestañas). */
export const SESSION_ACTIVITY_BROADCAST_MS = 30_000

/** Retorno de IDENT sin backend (desarrollo): pasado este tiempo se explica la espera (UI_SPEC §2.2). */
export const CALLBACK_WAIT_MS = 10_000

/* ---------------------------------------------------------------------------
 * Tiempos propios de SGI: Comando. Mismos valores que tenían en cada pantalla;
 * aquí solo reciben nombre (CAJ-STD-UI-001 §15.2 regla 3, §15.4).
 * ------------------------------------------------------------------------- */

/** Avisos en página (no toasts) que se cierran solos: Compañías, Territorio, Asignaciones. */
export const NOTICE_AUTO_CLOSE_MS = 5_000

/** Avisos de OBSINT (Consola OBSINT, configuración y monitoreo) que se cierran solos. */
export const OBSINT_NOTICE_AUTO_CLOSE_MS = 3_200

/** Resultado de responder un mensaje en la Consola OBSINT. */
export const OBSINT_ANSWER_FEEDBACK_MS = 8_000

/** Consulta periódica de notificaciones operativas y pánicos pendientes. */
export const NOTIFICATIONS_POLL_MS = 15_000

/** Actualización de las alarmas de Pánico en Consola. */
export const PANIC_ALARMS_REFRESH_MS = 15_000

/** Consola: refresco de la fuente de la pestaña activa (incumplimientos, VISINT, novedades…) mientras la página está visible. */
export const CONSOLE_SOURCE_REFRESH_MS = 60_000

/** Actualización de conversaciones en Comunicación. */
export const COMMUNICATION_POLL_MS = 15_000

/** Consignas · Ejecuciones: refresco silencioso de la página, el resumen y el detalle abierto mientras la página está visible. */
export const EXECUTIONS_REFRESH_MS = 15_000

/** Actualización en Comunicación mientras hay una conversación abierta. */
export const COMMUNICATION_CHAT_POLL_MS = 7_000

/** Actualización de la página de Operación y su detalle abierto. */
export const OPERATION_PAGE_POLL_MS = 4_000

/** Actualización del panel de comunicación OBSINT. */
export const OBSINT_COMM_POLL_MS = 10_000

/** Espera antes de pedir datos al servidor mientras cambian filtros (Comunicación). */
export const REQUEST_DEBOUNCE_MS = 200

/** Espera antes de cargar otra semana en Asignaciones mientras se navega. */
export const ASSIGNMENTS_WEEK_DEBOUNCE_MS = 180

/** Precarga de los modales de Asignaciones después de mostrar la semana. */
export const ASSIGNMENTS_PRELOAD_DELAY_MS = 1_500

/** Guardado automático del borrador de Asignaciones. */
export const ASSIGNMENTS_AUTOSAVE_MS = 15 * 60 * 1000

/** Cierre del menú de clientes del Dashboard al perder el foco (deja terminar el clic). */
export const MENU_BLUR_CLOSE_MS = 120

/** Liberación del enlace temporal de una descarga. */
export const OBJECT_URL_REVOKE_MS = 1_000

/** Liberación del enlace temporal del PDF de un reporte OBSINT (se abre en otra pestaña). */
export const OBSINT_REPORT_URL_REVOKE_MS = 60_000

/** Reloj de pantalla (hora actual). */
export const CLOCK_TICK_MS = 1_000

/** Cuenta regresiva de OBSINT. */
export const OBSINT_COUNTDOWN_TICK_MS = 250

/** Revisión de si el video en vivo va atrasado o en pausa. */
export const LIVE_VIDEO_CHECK_MS = 1_000

/** Tiempo máximo para recibir el primer cuadro del video en vivo. */
export const LIVE_STREAM_FIRST_FRAME_TIMEOUT_MS = 10_000

/** Vigilancia del video en vivo (reconexión). */
export const LIVE_STREAM_WATCHDOG_MS = 2_000

/** Espera de los candidatos de conexión WebRTC antes de enviar la oferta. */
export const ICE_GATHERING_TIMEOUT_MS = 2_000

/** Consulta del resultado en los simuladores del agente (UAT). */
export const AGENT_SIM_POLL_MS = 3_000

/** Reloj del simulador del agente (UAT). */
export const AGENT_SIM_CLOCK_TICK_MS = 30_000

/** Revisión del iframe de renovación de IDENT. */
export const IDENT_RENEW_POLL_MS = 100

/** Video en vivo: primera espera antes de reintentar; se duplica en cada fallo (2 s, 4 s, 8 s…). */
export const LIVE_STREAM_RETRY_MS = 2_000

/** Video en vivo: tope de la espera entre reintentos. */
export const LIVE_STREAM_RETRY_MAX_MS = 30_000

/** Video en vivo: tiempo máximo para que la reproducción arranque. */
export const LIVE_STREAM_START_TIMEOUT_MS = 12_000

/** Video en vivo: tiempo sin avanzar que se considera atascado. */
export const LIVE_STREAM_STALL_TIMEOUT_MS = 10_000

/** Video en vivo: segundos de atraso a partir de los cuales se ofrece volver al vivo. */
export const LIVE_BEHIND_S = 10

/** Grilla de cámaras: espera máxima para que se acomoden los videos antes de avisar. */
export const CAMERA_SETTLE_TIMEOUT_MS = 5_000

/** IDENT: renovar el token este tiempo antes de que venza. */
export const IDENT_RENEW_BEFORE_MS = 60_000

/** IDENT: tiempo máximo de la renovación silenciosa en el iframe. */
export const IDENT_RENEW_TIMEOUT_MS = 15_000

/** Fotos (Comunicación, Asignaciones): no reintentar una foto fallida antes de este tiempo. */
export const PHOTO_FAILURE_RETRY_MS = 120_000

/** Diferir a la siguiente tarea del bucle de eventos (después del render actual); no es una espera. */
export const NEXT_TASK_MS = 0

/** Seguimiento de escoltas: consulta del mapa en vivo si el backend no indica otra frecuencia (el celular envía cada 20 s). */
export const ESCORT_TRACKING_POLL_MS = 10_000

/** Reloj de «hace N s» y tiempo en ruta del Seguimiento de escoltas. */
export const ESCORT_CLOCK_TICK_MS = 1_000

/** Desplazamiento del vehículo entre dos posiciones en el mapa. */
export const ESCORT_VEHICLE_ANIMATION_MS = 1_500
