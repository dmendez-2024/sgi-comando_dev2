package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.assignments.AssignmentRolePolicy;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Cargos que reciben Comunicación y quién cuenta como supervisor en la lista de destinatarios. */
class CommunicationRecipientsTest {
    final CommunicationRecipients recipients = recipients();

    @Test void cargosElegibles() {
        for (String role : new String[] {"Agente de Seguridad", "AGENTE_SEGURIDAD", "Responsable de Punto", "Supervisor de Seguridad",
                "Supervisor de Seguridad CL", "Escolta Líder", "Monitor", "MONITOR", "Agente de Consola de Monitoreo Senior",
                "Coordinador de Compañía", "COORDINADOR DE COMPAÑIA", "COORDINADOR_COMPANIA"})
            assertTrue(recipients.eligible(role), role);
        for (String role : new String[] {"Asistente de Coordinación", "Jefe Regional", "Director Zonal", "Presidente", "", null})
            assertFalse(recipients.eligible(role), String.valueOf(role));
    }

    @Test void supervisorPorCargoOPorPuestoDeCoordinacion() {
        CommunicationShifts.Reference coordination = reference(null, UUID.randomUUID());
        CommunicationShifts.Reference point = reference(UUID.randomUUID(), null);
        assertTrue(recipients.supervisor("Supervisor de Seguridad", null), "Por cargo, sin turno");
        assertTrue(recipients.supervisor("Agente de Seguridad", coordination), "Agente con turno en coordinación");
        assertFalse(recipients.supervisor("Agente de Seguridad", point));
        assertFalse(recipients.supervisor("Agente de Seguridad", null));
    }

    @Test void monitorYCoordinadorNuncaSonSupervisores() {
        CommunicationShifts.Reference coordination = reference(null, UUID.randomUUID());
        assertFalse(recipients.supervisor("Monitor", coordination), "El Monitor trabaja en puestos de coordinación de monitoreo");
        assertFalse(recipients.supervisor("Agente de Consola de Monitoreo Senior", coordination));
        assertFalse(recipients.supervisor("Coordinador de Compañía", coordination));
        assertFalse(recipients.supervisor("Coordinador de Compañía", null));
    }

    private static CommunicationRecipients recipients() {
        CommunicationRecipients r = new CommunicationRecipients();
        r.roles = new AssignmentRolePolicy();
        return r;
    }

    private static CommunicationShifts.Reference reference(UUID postId, UUID coordinationPostId) {
        Instant now = Instant.now();
        return new CommunicationShifts.Reference(UUID.randomUUID(), UUID.randomUUID(), now, now.plusSeconds(3600), true,
            postId, null, null, null, null, coordinationPostId, null, null, null);
    }
}
