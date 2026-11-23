package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** "Evidencia de la sanción" en Notificar Incidente: sección propia, hasta 3 imágenes. */
class IncidentSanctionEvidenceTest {

    @Test
    void theSanctionHasItsOwnImageSection() {
        assertEquals("sanctionImages", IncidentEvidenceResource.field("sanction"));
        assertEquals("INCIDENT_SANCTION", IncidentEvidenceResource.target("sanction"));
        assertEquals("sanction", IncidentEvidenceResource.section("INCIDENT_SANCTION"));
    }

    @Test
    void descriptionAndResolutionAreUnchanged() {
        assertEquals("descriptionImages", IncidentEvidenceResource.field("description"));
        assertEquals("INCIDENT_DESCRIPTION", IncidentEvidenceResource.target("description"));
        assertEquals("INCIDENT_RESOLUTION", IncidentEvidenceResource.target("resolution"));
        assertEquals("resolution", IncidentEvidenceResource.section("INCIDENT_RESOLUTION"));
        assertNull(IncidentEvidenceResource.section("OPERATIONAL_REPORT"));
        assertThrows(BadRequestException.class, () -> IncidentEvidenceResource.field("otra"));
        assertThrows(BadRequestException.class, () -> IncidentEvidenceResource.target("otra"));
    }

    @Test
    void theSanctionAcceptsUpToThreeImages() {
        assertEquals(3, IncidentEvidenceResource.max("sanction"));
        assertEquals(5, IncidentEvidenceResource.max("description"));
        assertEquals(5, IncidentEvidenceResource.max("resolution"));
    }
}
