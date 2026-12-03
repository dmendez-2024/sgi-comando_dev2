package com.cajamarca.sgi.comando.security;

import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ReadOnlyRoleTest {
    private static SecurityIdentity identity(String... roles) {
        return QuarkusSecurityIdentity.builder().setPrincipal(new QuarkusPrincipal("consulta")).addRoles(java.util.Set.of(roles)).build();
    }

    @Test
    void consultaRecibePresidenteParaVerLoMismo() {
        SecurityIdentity out = new ReadOnlyAugmentor().augment(identity(ReadOnlyRole.ROLE), null).await().indefinitely();
        assertTrue(out.hasRole("PRESIDENTE"));
        assertTrue(ReadOnlyRole.isReadOnly(out));
        SecurityIdentity coord = new ReadOnlyAugmentor().augment(identity("COORDINADOR_COMPANIA"), null).await().indefinitely();
        assertFalse(coord.hasRole("PRESIDENTE"));
    }

    @Test
    void soloLosMetodosDeLecturaPasan() {
        for (String m : new String[] {"GET", "HEAD", "OPTIONS", "get"}) assertTrue(ReadOnlyRole.isSafeMethod(m), m);
        for (String m : new String[] {"POST", "PUT", "PATCH", "DELETE", null}) assertFalse(ReadOnlyRole.isSafeMethod(m), String.valueOf(m));
    }

    @Test
    void elFiltroRechazaEscriturasSoloAlRolDeConsulta() throws Exception {
        assertEquals(403, run(identity(ReadOnlyRole.ROLE, "PRESIDENTE"), "POST"));
        assertEquals(403, run(identity(ReadOnlyRole.ROLE, "PRESIDENTE", "COORDINADOR_COMPANIA"), "DELETE"));
        assertEquals(0, run(identity(ReadOnlyRole.ROLE, "PRESIDENTE"), "GET"));
        assertEquals(0, run(identity("PRESIDENTE"), "POST"));
    }

    /** Devuelve el estado con el que el filtro abortó la petición, o 0 si la dejó pasar. */
    private static int run(SecurityIdentity id, String method) throws Exception {
        ReadOnlyAccessFilter filter = new ReadOnlyAccessFilter();
        Field f = ReadOnlyAccessFilter.class.getDeclaredField("identity");
        f.setAccessible(true);
        f.set(filter, id);
        AtomicReference<Response> aborted = new AtomicReference<>();
        ContainerRequestContext ctx = (ContainerRequestContext) Proxy.newProxyInstance(getClass0(), new Class<?>[] {ContainerRequestContext.class},
            (p, m, a) -> switch (m.getName()) {
                case "getMethod" -> method;
                case "abortWith" -> { aborted.set((Response) a[0]); yield null; }
                default -> null;
            });
        filter.filter(ctx);
        return aborted.get() == null ? 0 : aborted.get().getStatus();
    }

    private static ClassLoader getClass0() { return ReadOnlyRoleTest.class.getClassLoader(); }
}
