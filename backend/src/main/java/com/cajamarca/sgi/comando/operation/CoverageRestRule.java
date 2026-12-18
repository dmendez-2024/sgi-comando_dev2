package com.cajamarca.sgi.comando.operation;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Regla de descanso de la reasignación desde Consola (inasistencia efectiva y programada), para cualquier horario y
 * duración de turno. Solo mira los turnos publicados del agente.
 * <ul>
 *   <li>Jornada cubierta: desde la incorporación del reemplazo hasta el fin del turno. En la inasistencia programada la
 *       incorporación es el inicio previsto; en la efectiva, la hora en que se aplica la cobertura.</li>
 *   <li>Cruce: un turno que se superpone con la jornada cubierta deja al agente ocupado.</li>
 *   <li>Descanso previo: desde el fin de su último turno hasta la incorporación debe pasar al menos la duración de ese
 *       turno.</li>
 *   <li>Descanso posterior: desde el fin del turno cubierto debe pasar al menos la duración de la jornada cubierta. Un
 *       único turno dentro de ese margen se puede liberar (ADELANTO); dos o más, o uno que no se puede liberar, dejan al
 *       agente sin poder ser elegido.</li>
 * </ul>
 */
public final class CoverageRestRule {
    private CoverageRestRule() {}

    /** Turno publicado del agente. releasable: está en un plan Publicado y es de un Puesto operativo. */
    public record Shift(UUID assignmentId, Instant startsAt, Instant endsAt, boolean releasable) {}

    public enum Status { FREE, ADVANCE, BUSY, NO_REST_BEFORE, NO_REST_AFTER }

    /** released: el turno que se libera, solo con ADVANCE. */
    public record Result(Status status, Shift released) {
        public boolean selectable() { return status == Status.FREE || status == Status.ADVANCE; }
    }

    /** Incorporación del reemplazo: el inicio del turno o, si ya empezó, el momento actual. */
    public static Instant incorporation(Instant targetStart, Instant now) {
        return now.isAfter(targetStart) ? now : targetStart;
    }

    public static Result evaluate(Instant incorporation, Instant targetEnd, List<Shift> own) {
        if (own.stream().anyMatch(s -> s.startsAt().isBefore(targetEnd) && s.endsAt().isAfter(incorporation)))
            return new Result(Status.BUSY, null);
        Shift previous = own.stream().filter(s -> !s.endsAt().isAfter(incorporation))
                .max(Comparator.comparing(Shift::endsAt)).orElse(null);
        if (previous != null && Duration.between(previous.endsAt(), incorporation)
                .compareTo(Duration.between(previous.startsAt(), previous.endsAt())) < 0)
            return new Result(Status.NO_REST_BEFORE, null);
        Instant restUntil = targetEnd.plus(Duration.between(incorporation, targetEnd));
        List<Shift> after = own.stream()
                .filter(s -> !s.startsAt().isBefore(targetEnd) && s.startsAt().isBefore(restUntil)).toList();
        if (after.isEmpty()) return new Result(Status.FREE, null);
        if (after.size() == 1 && after.getFirst().releasable()) return new Result(Status.ADVANCE, after.getFirst());
        return new Result(Status.NO_REST_AFTER, null);
    }
}
