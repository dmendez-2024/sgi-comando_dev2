package com.cajamarca.sgi.comando.consignments;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Las evidencias de una consigna quedan numeradas 1..n (E1, E2, ...) sin huecos ni repetidos (sin base de datos). */
class ConsignmentEvidenceOrderTest {
    private static ConsignmentEvidence evidence(int order) {
        var e=new ConsignmentEvidence();e.id=UUID.randomUUID();e.sortOrder=order;return e;
    }
    private static List<Integer> orders(List<ConsignmentEvidence> list) {
        return list.stream().map(e->e.sortOrder).toList();
    }

    @Test void borrarLaPrimeraYAgregarOtraNoRepiteNumeros() {
        // E1, E2 → se borra E1 → queda E2 con 2; antes la nueva tomaba count+1 = 2 y se repetía.
        var remaining=new ArrayList<>(List.of(evidence(2)));
        ConsignmentResource.renumber(remaining);
        assertEquals(List.of(1),orders(remaining));
        int next=remaining.size()+1;
        assertEquals(2,next);
    }

    @Test void cierraHuecosYConservaElOrden() {
        var a=evidence(1);var b=evidence(3);var c=evidence(7);
        var list=List.of(a,b,c);
        ConsignmentResource.renumber(list);
        assertEquals(List.of(1,2,3),orders(list));
        assertSame(b,list.get(1));
    }

    @Test void reparaNumerosYaRepetidos() {
        var list=List.of(evidence(1),evidence(2),evidence(2));
        ConsignmentResource.renumber(list);
        assertEquals(List.of(1,2,3),orders(list));
    }

    @Test void sinEvidenciasNoHaceNada() {
        assertTrue(ConsignmentResource.renumber(List.of()).isEmpty());
    }
}
