package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class NotificationPendingCasesTest {
    private final UUID tenant = UUID.randomUUID(), company = UUID.randomUUID();

    @Test void noScopeReturnsNoCasesWithoutQuerying() {
        NotificationResource resource = new NotificationResource();
        resource.scope = scope(Set.of());
        assertEquals(new NotificationResource.Feed(0, List.of()), resource.pending());
    }

    @Test void readingTheBellDoesNotRemoveThePendingCase() {
        Fixture fixture = new Fixture();
        Object[] row = incident("PENDING");
        fixture.rows.add(row);
        fixture.readIds.add("incident:" + row[0]);
        assertEquals(0, fixture.resource.list().total(), "Bell keeps hiding read notifications");
        fixture.sql.clear();
        NotificationResource.Feed pending = fixture.resource.pending();
        assertEquals(1, pending.total());
        assertEquals("incident:" + row[0], pending.items().getFirst().id());
        assertTrue(fixture.sql.stream().noneMatch(sql -> sql.contains("operational_notification_read")),
            "Pending cases must not depend on notification read markers");
    }

    @Test void draftsAndTerminalStatesAreExcludedButCasesInProgressRemain() {
        Fixture fixture = new Fixture();
        for (String status : List.of("DRAFT", "FINALIZED", "APPROVED", "DISCARDED", "COMPLETED", "RESOLVED", "CLOSED",
                                    "PENDING", "IN_PROGRESS", "CRITICAL", "ACKNOWLEDGED", "ESCALATED")) {
            fixture.rows.add(incident(status));
        }
        NotificationResource.Feed pending = fixture.resource.pending();
        assertEquals(5, pending.total());
        assertEquals(Set.of("PENDING", "IN_PROGRESS", "CRITICAL", "ACKNOWLEDGED", "ESCALATED"),
            new HashSet<>(pending.items().stream().map(NotificationResource.Item::status).toList()));
    }

    @Test void pendingCasesAreNotTruncatedAndQueriesBindOnlyTheUserScope() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 125; i++) fixture.rows.add(incident("PENDING"));
        NotificationResource.Feed pending = fixture.resource.pending();
        assertEquals(125, pending.total());
        assertEquals(125, pending.items().size());
        assertEquals(7, fixture.sql.size());
        assertTrue(fixture.sql.stream().noneMatch(sql -> sql.contains("limit 100")));
        for (Map<String, Object> parameters : fixture.parameters) {
            assertEquals(tenant, parameters.get("tenant"));
            assertEquals(Set.of(company), parameters.get("companies"));
        }
        fixture.sql.clear();
        assertEquals(100, fixture.resource.list().items().size(), "Bell preview is still bounded");
        assertTrue(fixture.sql.stream().anyMatch(sql -> sql.contains("limit 100")));
    }

    private Object[] incident(String status) {
        return new Object[]{UUID.randomUUID(), "INC-1", "Caso pendiente", "HIGH", status,
            Instant.parse("2026-11-23T12:00:00Z"), company, "Compañía", "Cliente", "Punto", "Puesto"};
    }

    private OperationalScopeService scope(Set<UUID> companies) {
        return new OperationalScopeService() {
            @Override public Set<UUID> allowedCompanyIdsForCompanyRoles() { return companies; }
        };
    }

    private class Fixture {
        final List<Object[]> rows = new ArrayList<>();
        final List<String> readIds = new ArrayList<>(), sql = new ArrayList<>();
        final List<Map<String, Object>> parameters = new ArrayList<>();
        final NotificationResource resource = new NotificationResource();

        Fixture() {
            resource.scope = scope(Set.of(company));
            resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
            resource.identity = QuarkusSecurityIdentity.builder().setPrincipal(new QuarkusPrincipal("director@test.ec")).build();
            resource.em = (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{EntityManager.class},
                (proxy, method, args) -> {
                    if (!method.getName().equals("createNativeQuery")) throw new UnsupportedOperationException(method.getName());
                    String statement = (String) args[0];
                    sql.add(statement);
                    Map<String, Object> bound = new HashMap<>();
                    parameters.add(bound);
                    return Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Query.class}, (query, operation, values) -> {
                        if (operation.getName().equals("setParameter")) { bound.put((String) values[0], values[1]); return query; }
                        if (operation.getName().equals("getResultList")) {
                            if (statement.contains("operational_notification_read")) return readIds;
                            if (statement.contains("from incident_notification i")) return rows;
                            return List.of();
                        }
                        throw new UnsupportedOperationException(operation.getName());
                    });
                });
        }
    }
}
