package com.cajamarca.sgi.comando.security;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class IdentIdentityProviderRolesTest {
    @Test
    void responsableDePuntoUsaPermisosDeAgenteSoloEnOperador() {
        assertEquals(Set.of("AGENTE_SEGURIDAD"),
                IdentIdentityProvider.operatorRoles(Set.of("RESPONSABLE_DE_PUNTO")));
        assertEquals(Set.of("AGENTE_SEGURIDAD"),
                IdentIdentityProvider.operatorRoles(Set.of("Responsable de Punto")));
        assertEquals(Set.of(), IdentIdentityProvider.operatorRoles(Set.of("DIRECTOR_NACIONAL")));
        assertEquals(Set.of("RESPONSABLE_DE_PUNTO"),
                IdentIdentityProvider.comandoRoles(Set.of("RESPONSABLE_DE_PUNTO")));
    }

    @Test
    void escoltaLiderUsaPerfilOperativoDeAgente() {
        assertEquals(Set.of("AGENTE_SEGURIDAD"), IdentIdentityProvider.operatorRoles(Set.of("Escolta Líder")));
        assertEquals(Set.of("AGENTE_SEGURIDAD"), IdentIdentityProvider.operatorRoles(Set.of("ESCOLTA_LIDER")));
        assertEquals(Set.of("AGENTE_SEGURIDAD"), IdentIdentityProvider.operatorRoles(Set.of("ESCOLTA_SEGURIDAD")));
        assertEquals(Set.of("Escolta Líder"), IdentIdentityProvider.comandoRoles(Set.of("Escolta Líder")));
        assertEquals(Set.of("ESCOLTA_LIDER"), IdentIdentityProvider.normalizedGroups(Set.of("Escolta Líder")));
        assertEquals(Set.of("AGENTE_DE_SEGURIDAD"), IdentIdentityProvider.normalizedGroups(Set.of("Agente de Seguridad")));
    }

    @Test
    void miRutaSoloReconoceCargoOriginalDeEscolta() {
        var escort = io.quarkus.security.runtime.QuarkusSecurityIdentity.builder()
            .setPrincipal(new io.quarkus.security.runtime.QuarkusPrincipal("escort"))
            .addRole("AGENTE_SEGURIDAD")
            .addAttribute(IdentIdentity.SOURCE, true)
            .addAttribute(IdentIdentity.PROGRAM, "SGI_OPR")
            .addAttribute(IdentIdentity.ORIGINAL_OPERATOR_GROUPS, Set.of("ESCOLTA_LIDER"))
            .build();
        var agent = io.quarkus.security.runtime.QuarkusSecurityIdentity.builder()
            .setPrincipal(new io.quarkus.security.runtime.QuarkusPrincipal("agent"))
            .addRole("AGENTE_SEGURIDAD")
            .addAttribute(IdentIdentity.SOURCE, true)
            .addAttribute(IdentIdentity.PROGRAM, "SGI_OPR")
            .addAttribute(IdentIdentity.ORIGINAL_OPERATOR_GROUPS, Set.of("AGENTE_SEGURIDAD"))
            .build();
        assertTrue(IdentIdentity.isEscortLeader(escort));
        assertFalse(IdentIdentity.isEscortLeader(agent));
    }

    @Test
    void gerenciaGeneralConservaSuRolSinRecibirPresidencia() {
        assertEquals(Set.of("GERENCIA_GENERAL"),
                IdentIdentityProvider.comandoRoles(Set.of("GERENCIA_GENERAL")));
        assertEquals(Set.of("PRESIDENTE"),
                IdentIdentityProvider.comandoRoles(Set.of("PRESIDENTE")));
        assertEquals(Set.of("DIRECTOR_NACIONAL"),
                IdentIdentityProvider.comandoRoles(Set.of("DIRECTOR_NACIONAL")));
    }
}
