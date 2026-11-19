package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** La campana muestra al dueño sus conversaciones de Comunicación con respuestas sin leer, y a nadie más. */
@QuarkusTest
class NotificationCommunicationTest {
    @Inject EntityManager em;

    @Test void respuestasSinLeerSoloParaElDueno() {
        UUID tenant = UUID.randomUUID(), company = UUID.randomUUID();
        String owner = "dueno@" + UUID.randomUUID() + ".ec";
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into communication_conversation(id,instance_country_id,company_id,owner_username,employee_id,agent_name,agent_role,point_name,
                agent_visible,status,owner_unread,agent_unread,last_message_at,created_at,updated_at)
            values (:id,:tenant,:company,:owner,:employee,'Bailon Leon Jhonny Ramon','Agente de Seguridad','Acceso Principal',true,'OPEN',2,0,now(),now(),now())""")
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant).setParameter("company", company)
            .setParameter("owner", owner).setParameter("employee", UUID.randomUUID()).executeUpdate());

        var mine = QuarkusTransaction.requiringNew().call(() -> resource(tenant, company, owner).list());
        var item = mine.items().stream().filter(i -> "COMUNICACION_RESPUESTA".equals(i.type())).findFirst().orElseThrow();
        assertEquals("Comunicación", item.destination());
        assertEquals("Respuesta de Bailon. J • Agente de Seguridad (2)", item.title());
        assertEquals("Acceso Principal", item.pointName());

        var others = QuarkusTransaction.requiringNew().call(() -> resource(tenant, company, "otro@cajamarca.ec").list());
        assertTrue(others.items().stream().noneMatch(i -> "COMUNICACION_RESPUESTA".equals(i.type())));
    }

    private NotificationResource resource(UUID tenant, UUID company, String user) {
        NotificationResource r = new NotificationResource();
        r.em = em;
        r.tenant = new TenantContext() { public UUID instanceCountryId() { return tenant; } };
        r.scope = new OperationalScopeService() { public Set<UUID> allowedCompanyIdsForCompanyRoles() { return Set.of(company); } };
        r.identity = QuarkusSecurityIdentity.builder().setPrincipal(new QuarkusPrincipal(user)).build();
        return r;
    }
}
