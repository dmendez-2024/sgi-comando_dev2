package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.ws.rs.ForbiddenException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DashboardEmptyScopeTest {
    @Test void missingCompanyAssignmentDoesNotFallBackToTheRegion() {
        OperationalScopeService scope = new OperationalScopeService() {
            @Override public Set<UUID> allowedCompanyIds() { throw new AssertionError("Territorial fallback exposes other companies"); }
            @Override public Set<UUID> allowedCompanyIdsForCompanyRoles() { return Set.of(); }
            // The real denial message reads the security identity and the database; a unit stub only rejects.
            @Override public void requireCompanyForCompanyRoles(UUID companyId) { throw new ForbiddenException(); }
            @Override public void requireCompany(UUID companyId) { throw new ForbiddenException(); }
        };
        DashboardResource resource = new DashboardResource();
        resource.scope = scope;
        assertEquals(0L, resource.humanFactor(null, null).assignedPersonnel().longValue());
        assertThrows(ForbiddenException.class, () -> resource.humanFactor(UUID.randomUUID(), null));
        // EntityManager is intentionally absent: an empty scope must never query operational data.
        assertEquals(0, resource.suitability(null, null, null).idEvaluatedPoints());
        assertEquals(0, resource.consignmentCompliance(null, null, null, null).expectedExecutions());
        assertEquals(0, resource.operationalCoverage(null, null, null).evaluatedPoints());
        assertEquals(0, resource.supervisionRouteCompliance(null, null, null).expectedPointVisits());
        assertEquals(0, resource.missedReliefs(null, null, null).assignedShifts());
        assertEquals(0, resource.confirmedAbsences(null, null, null, null).confirmedAbsences());
        assertThrows(ForbiddenException.class, () -> resource.confirmedAbsences(null, UUID.randomUUID(), null, null));
        assertEquals(0, resource.criticalIncidents(null, null, null).reportedCriticalIncidents());
        assertEquals(0, resource.metrics(null, null, null, null).recordedReliefs());
        assertEquals(0, resource.personnelRotation(null, null, null, null).totalDepartures());
        assertTrue(resource.operationalRiskTrend(null, null, null, "7d").stream().allMatch(row -> row.scheduledPoints() == 0));
        assertThrows(ForbiddenException.class, () -> resource.metrics(null, UUID.randomUUID(), null, null));
        DashboardPointLocationsResource locations = new DashboardPointLocationsResource();
        locations.scope = scope;
        assertTrue(locations.locations(null).isEmpty());
        assertThrows(ForbiddenException.class, () -> locations.locations(UUID.randomUUID()));
    }
}
