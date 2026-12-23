package com.cajamarca.sgi.comando.smc;

import java.math.BigDecimal;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkillProfilesTest {
    String payload(String access) {
        String[] names={"Control de Acceso","Patrullas Operativas","Criterio Operativo","Condición Táctica","Atención al Cliente","Porte Cajamarca","Asistencia","Liderazgo"};
        return "["+String.join(",",Arrays.stream(names).map(n->"{\"skill\":\""+n+"\",\"ph\":"+(n.equals(names[0])?access:"5")+"}").toList())+"]";
    }
    @Test void mapsByNameKeepsPrecisionAndCapsEachSkill() {
        var a=SkillProfiles.decode(payload("0.024"));
        assertEquals(new BigDecimal("0.024"),a.skillAccess);
        assertEquals(new BigDecimal("5"),a.skillDiscipline);
        var r=new SkillProfiles.Requirements();
        r.skillAccess=r.skillPatrol=r.skillObservation=r.skillTactical=r.skillCustomer=r.skillCommunication=r.skillDiscipline=r.skillResponse=new BigDecimal("4");
        // Surplus in seven skills cannot offset the low access PH: 28.024 / 32.
        assertEquals(new BigDecimal("87.6"),SkillProfiles.compatibility(a,r));
        a.skillAccess=new BigDecimal("3.999");
        assertTrue(a.skillAccess.compareTo(r.skillAccess)<0);
        assertEquals(new BigDecimal("100.0"),SkillProfiles.compatibility(a,r));
        assertNull(SkillProfiles.compatibility(null,r));assertNull(SkillProfiles.compatibility(a,null));
    }
    @Test void missingDuplicateInvalidAndZeroAreDifferent() {
        assertNull(SkillProfiles.decode("[]"));
        assertNull(SkillProfiles.decode(payload("0.0001")));
        assertNull(SkillProfiles.decode(payload("6")));
        assertNull(SkillProfiles.decode(payload("0").replace("Patrullas Operativas","Control de Acceso")));
        assertEquals(0,SkillProfiles.decode(payload("0")).skillAccess.signum());
    }
}
