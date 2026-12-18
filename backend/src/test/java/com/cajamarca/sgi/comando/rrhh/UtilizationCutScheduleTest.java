package com.cajamarca.sgi.comando.rrhh;

import com.cronutils.model.CronType;
import com.cronutils.model.definition.CronDefinitionBuilder;
import com.cronutils.model.time.ExecutionTime;
import com.cronutils.parser.CronParser;
import io.quarkus.scheduler.Scheduled;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** M05-1 del documento «DEV 2 · Motor de utilización»: cron, zona, próxima ejecución y reloj del programador. */
class UtilizationCutScheduleTest {
    static final ZoneId EC = ZoneId.of("America/Guayaquil");
    static ZonedDateTime ec(String local) { return LocalDateTime.parse(local).atZone(EC); }

    /** Cron por defecto del corte (el de la anotación; en las pruebas se apaga por configuración). */
    static Scheduled cutSchedule() throws NoSuchMethodException {
        return UtilizationCutRunner.class.getDeclaredMethod("atCutTime").getAnnotation(Scheduled.class);
    }

    @Test void m05_1_cronDeDosCortesDiariosEnHoraDeEcuador() throws Exception {
        Scheduled s = cutSchedule();
        assertEquals("America/Guayaquil", s.timeZone());
        String expr = s.cron().substring(s.cron().indexOf(':') + 1, s.cron().lastIndexOf('}'));
        assertEquals("0 0 2,14 * * ?", expr);
        ExecutionTime cron = ExecutionTime.forCron(new CronParser(CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ)).parse(expr));
        assertEquals(ec("2026-12-17T02:00"), cron.nextExecution(ec("2026-12-17T01:59")).orElseThrow());
        assertEquals(ec("2026-12-17T14:00"), cron.nextExecution(ec("2026-12-17T02:00")).orElseThrow());
        assertEquals(ec("2026-12-17T14:00"), cron.nextExecution(ec("2026-12-17T13:59")).orElseThrow());
        assertEquals(ec("2026-12-18T02:00"), cron.nextExecution(ec("2026-12-17T14:00")).orElseThrow());
        int runs = 0;
        for (ZonedDateTime t = ec("2026-12-17T00:00").minusSeconds(1); ; ) {
            t = cron.nextExecution(t).orElseThrow();
            if (!t.isBefore(ec("2026-12-18T00:00"))) break;
            runs++;
        }
        assertEquals(2, runs, "Solo dos cortes programados por día");
    }

    /** Programador con reloj fijo y un almacén de cortes simulado (sin base de datos). */
    static final class FakeStore extends UtilizationCutStore {
        final Set<String> done = new HashSet<>();
        final List<String> computed = new ArrayList<>();
        final List<Instant> computedAt = new ArrayList<>();
        @Override public UUID claim(LocalDate cutDate, String slot, Instant now) {
            return done.add(cutDate + " " + slot) ? UUID.nameUUIDFromBytes((cutDate + slot).getBytes()) : null;
        }
        @Override public CutSummary computeAndSave(UUID cutId, Instant now) {
            computed.add(cutId.toString()); computedAt.add(now);
            return new CutSummary(2, 1, 0, Map.of("CALCULADO", 1, "PROYECCION_INCOMPLETA", 1));
        }
        @Override public UUID scope() { return new UUID(0, 1); }
        @Override public int purge(LocalDate before) { return 0; }
    }

    @Test void m05_1_conRelojFijoCadaFranjaSeCalculaUnaSolaVez() {
        UtilizationCutRunner runner = new UtilizationCutRunner();
        FakeStore store = new FakeStore();
        runner.store = store;
        for (String local : List.of("2026-12-17T01:59", "2026-12-17T02:00", "2026-12-17T13:59", "2026-12-17T14:00", "2026-12-17T14:15")) {
            runner.clock = Clock.fixed(ec(local).toInstant(), ZoneOffset.UTC);
            runner.runDue();
        }
        assertEquals(Set.of("2026-12-16 14:00", "2026-12-17 02:00", "2026-12-17 14:00"), store.done);
        assertEquals(3, store.computed.size(), "13:59 y 14:15 encuentran su franja ya calculada");
        assertEquals(ec("2026-12-17T02:00").toInstant(), store.computedAt.get(1), "Usa el reloj del programador");
        assertEquals(ec("2026-12-17T14:00").toInstant(), UtilizationCutRunner.scheduledAt(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-17"), "14:00")));
    }
}
