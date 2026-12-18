package com.cajamarca.sgi.comando.rrhh;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.*;
import java.util.UUID;

/**
 * Motor de utilización automático (DEV-04, diapositiva 14): un corte a las 02:00 y otro a las 14:00, hora de Ecuador
 * continental. Cada corte calcula de las 00:00 de su fecha a 56 días; las pantallas leen el último corte OK y no
 * recalculan (sin recálculo manual).
 *
 * <p>Recuperación: al arrancar (al minuto) y cada 15 minutos se revisa el corte vigente; si falta (servidor apagado a
 * la hora del corte, despliegue) o falló, se calcula, hasta {@link UtilizationCutStore#MAX_ATTEMPTS} intentos. Mientras
 * tanto las pantallas siguen con el último corte OK. Un corte ya OK nunca se repite.
 */
@ApplicationScoped
public class UtilizationCutRunner {
    private static final Logger LOG = Logger.getLogger(UtilizationCutRunner.class);
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");

    @Inject UtilizationCutStore store;
    /** Reloj de los cortes: el del sistema; las pruebas lo fijan. */
    Clock clock = Clock.systemUTC();

    /** Corte vigente: el último de las 02:00 o 14:00 que ya pasó. */
    public record Slot(LocalDate date, String label) {}

    static Slot dueSlot(ZonedDateTime now) {
        ZonedDateTime local = now.withZoneSameInstant(ZONE);
        if (local.getHour() >= 14) return new Slot(local.toLocalDate(), "14:00");
        if (local.getHour() >= 2) return new Slot(local.toLocalDate(), "02:00");
        return new Slot(local.toLocalDate().minusDays(1), "14:00");
    }

    // Configurables para poder apagarlos en las pruebas (%test ... = off); en los demás perfiles valen los de aquí.
    @Scheduled(cron = "${sgi.utilization.cut.cron:0 0 2,14 * * ?}", timeZone = "America/Guayaquil", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void atCutTime() { runDue(); }

    @Scheduled(every = "${sgi.utilization.cut.recovery-every:15m}", delayed = "1m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void recover() { runDue(); }

    /** Hora programada de la franja (02:00 o 14:00 de su fecha, en Ecuador). */
    static Instant scheduledAt(Slot slot) { return slot.date().atTime(LocalTime.parse(slot.label())).atZone(ZONE).toInstant(); }

    /**
     * Calcula el corte vigente si corresponde. synchronized: la hora del corte y la recuperación no corren a la vez en
     * este servidor; entre servidores lo impide {@link UtilizationCutStore#claim}. Cada ejecución queda registrada con
     * su identificador, ámbito, hora programada y real, duración, conteos y resultado (sin nombres ni cédulas).
     */
    synchronized void runDue() {
        Instant startedAt = clock.instant();
        Slot slot = dueSlot(startedAt.atZone(ZONE));
        UUID cutId;
        try {
            cutId = store.claim(slot.date(), slot.label(), startedAt);
        } catch (RuntimeException e) {
            // Otro servidor tomó el mismo corte (índice único) o la base no está disponible: se reintenta en la próxima revisión.
            LOG.debugf(e, "utilization_cut %s %s no tomado", slot.date(), slot.label());
            return;
        }
        if (cutId == null) return;
        long t0 = System.nanoTime();
        try {
            UtilizationCutStore.CutSummary r = store.computeAndSave(cutId, startedAt);
            LOG.infof("utilization_cut id=%s ambito=%s corte=%s %s programado=%s real=%s duracion_ms=%d procesados=%d calculables=%d fallidos=%d por_causa=%s resultado=OK",
                cutId, store.scope(), slot.date(), slot.label(), scheduledAt(slot), startedAt, (System.nanoTime() - t0) / 1_000_000,
                r.processed(), r.computable(), r.failed(), r.byStatus());
        } catch (RuntimeException e) {
            LOG.errorf(e, "utilization_cut id=%s corte=%s %s programado=%s real=%s duracion_ms=%d resultado=FAILED",
                cutId, slot.date(), slot.label(), scheduledAt(slot), startedAt, (System.nanoTime() - t0) / 1_000_000);
            try { store.fail(cutId, e.getClass().getSimpleName() + ": " + e.getMessage(), clock.instant()); }
            catch (RuntimeException again) { LOG.errorf(again, "utilization_cut id=%s no se pudo marcar como fallido", cutId); }
            return;
        }
        try { store.purge(slot.date().minusDays(UtilizationCutStore.RETENTION_DAYS)); }
        catch (RuntimeException e) { LOG.warnf(e, "utilization_cut limpieza de cortes viejos"); }
    }
}
