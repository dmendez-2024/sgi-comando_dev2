package com.cajamarca.sgi.comando.assignments;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssignmentOverlapGuardTest {
    private static Instant t(int hour) { return Instant.parse("2026-12-04T00:00:00Z").plusSeconds(hour * 3600L); }

    @Test
    void sameNightInTwoPostsOverlaps() {
        // El caso de la captura: Turno Nocturno 19:00-07:00 en dos puestos el mismo día.
        assertTrue(AssignmentOverlapGuard.overlaps(t(19), t(31), t(19), t(31)));
        assertTrue(AssignmentOverlapGuard.overlaps(t(19), t(31), t(25), t(37)), "cruce parcial");
    }

    @Test
    void shiftsThatOnlyTouchDoNotOverlap() {
        assertFalse(AssignmentOverlapGuard.overlaps(t(7), t(19), t(19), t(31)), "terminar cuando el otro empieza no es cruce");
        assertFalse(AssignmentOverlapGuard.overlaps(t(7), t(19), t(31), t(43)));
    }

    @Test
    void lockOrderIsStableAndWithoutDuplicates() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a"), b = UUID.fromString("00000000-0000-0000-0000-00000000000b");
        assertEquals(List.of(a, b), AssignmentOverlapGuard.lockOrder(List.of(b, a, b, a)), "mismo orden pidan como lo pidan: sin esperas en círculo");
        assertEquals(List.of(a), AssignmentOverlapGuard.lockOrder(java.util.Arrays.asList(null, a)));
    }

    @Test
    void detectionLooksOnlyAtLiveAssignmentsOfTheSameEmployee() {
        String sql = AssignmentOverlapGuard.OVERLAPS_SQL;
        assertTrue(sql.contains("a1.status<>'REMOVED'") && sql.contains("a2.status<>'REMOVED'"), "una asignación retirada no cuenta");
        assertTrue(sql.contains("coalesce(a2.actual_employee_id, a2.employee_id)=coalesce(a1.actual_employee_id, a1.employee_id)"), "quien cubre es el efectivo");
        assertTrue(sql.contains("s2.starts_at<s1.ends_at and s2.ends_at>s1.starts_at"), "mismo criterio de cruce que AssignmentResource.blockers");
        assertTrue(sql.contains("a2.id>a1.id"), "cada pareja una sola vez");
    }
}
