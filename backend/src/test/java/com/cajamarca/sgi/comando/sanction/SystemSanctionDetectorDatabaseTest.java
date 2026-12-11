package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SystemSanctionDetectorDatabaseTest {
    @Inject EntityManager em;

    void insert(String table, Object... values) {
        var q=em.createNativeQuery("insert into " + table + " values(" + String.join(",",Collections.nCopies(values.length,"?")) + ")");
        for(int i=0;i<values.length;i++) q.setParameter(i+1,values[i]);
        q.executeUpdate();
    }

    @Test void skipsUnsynchronizedAssignmentAndProcessesOtherWindows() {
        QuarkusTransaction.requiringNew().run(()->{
            for(String ddl:List.of(
                "patrol_definition(id uuid,instance_country_id uuid,protocol_id uuid,name text,status text,structure_type text,schedule_type text,window_start time,window_end time)",
                "patrol_protocol(id uuid,instance_country_id uuid,status text)",
                "patrol_protocol_post_scope(protocol_id uuid,instance_country_id uuid,post_id uuid)",
                "post(id uuid,instance_country_id uuid,point_id uuid)",
                "shift_occurrence(id uuid,instance_country_id uuid,post_id uuid,required boolean,starts_at timestamptz,ends_at timestamptz)",
                "operational_assignment(id uuid,instance_country_id uuid,shift_occurrence_id uuid,assignment_plan_id uuid,status text,actual_employee_id uuid,employee_id uuid,actual_assigned_at timestamptz,assigned_at timestamptz)",
                "assignment_plan(id uuid,instance_country_id uuid,status text)",
                "assignment_publication(instance_country_id uuid,assignment_plan_id uuid,published_at timestamptz)",
                "operator_shift_sync(instance_country_id uuid,assignment_id uuid,primary key(instance_country_id,assignment_id))",
                "operator_relief_submission(instance_country_id uuid,assignment_id uuid)",
                "patrol_plan(id uuid,instance_country_id uuid,patrol_definition_id uuid)",
                "patrol_execution(instance_country_id uuid,assignment_id uuid,patrol_plan_id uuid,patrol_definition_id uuid,started_at timestamptz)",
                "operator_shift_patrol_omission(id uuid primary key,instance_country_id uuid,assignment_id uuid,employee_id uuid,patrol_definition_id uuid,point_id uuid,post_id uuid,shift_id uuid,window_start timestamptz,window_end timestamptz,foreign key(instance_country_id,assignment_id) references operator_shift_sync(instance_country_id,assignment_id))",
                "sanction(instance_country_id uuid,origin_type text,origin_id uuid)",
                "operational_setting(instance_country_id uuid,setting_key text,setting_value text)"))
                em.createNativeQuery("create temp table " + ddl + " on commit drop").executeUpdate();

            UUID tenantId=UUID.randomUUID(), protocol=UUID.randomUUID(), definition=UUID.randomUUID(), plan=UUID.randomUUID();
            UUID assignmentWithout=UUID.randomUUID(), assignmentWith=UUID.randomUUID(), employee=UUID.randomUUID();
            UUID point=UUID.randomUUID(),postWithout=UUID.randomUUID(),postWith=UUID.randomUUID(),shiftWithout=UUID.randomUUID(),shiftWith=UUID.randomUUID();
            Instant current=Instant.now(); Instant start=current.minusSeconds(4*3600), end=current.plusSeconds(3600);
            LocalTime windowStart=current.minusSeconds(3*3600).atZone(ZoneId.of("America/Guayaquil")).toLocalTime().withSecond(0).withNano(0);
            LocalTime windowEnd=windowStart.plusMinutes(30);
            insert("patrol_protocol",protocol,tenantId,"ACTIVO");
            insert("patrol_definition",definition,tenantId,protocol,"Patrulla", "ACTIVO","CLOSED","PROGRAMMED",windowStart,windowEnd);
            insert("assignment_plan",plan,tenantId,"PUBLISHED");
            for(UUID post:List.of(postWithout,postWith)) {
                insert("post",post,tenantId,point);
                insert("patrol_protocol_post_scope",protocol,tenantId,post);
            }
            insert("shift_occurrence",shiftWithout,tenantId,postWithout,true,start,end);
            insert("shift_occurrence",shiftWith,tenantId,postWith,true,start,end);
            insert("operational_assignment",assignmentWithout,tenantId,shiftWithout,plan,"PUBLISHED",employee,employee,start,start);
            insert("operational_assignment",assignmentWith,tenantId,shiftWith,plan,"PUBLISHED",employee,employee,start,start);
            insert("operator_relief_submission",tenantId,assignmentWithout);
            insert("operator_relief_submission",tenantId,assignmentWith);

            var detector=new SystemSanctionDetector(); detector.em=em;
            detector.tenant=new TenantContext() { @Override public UUID instanceCountryId() { return tenantId; } };
            List<SanctionService.SystemSanction> created=new ArrayList<>();
            detector.sanctions=new SanctionService() {
                @Override public SanctionEntity createFromSystem(SystemSanction s) { created.add(s); return null; }
            };
            var config=SanctionSettings.systemFaults(Map.of());
            assertFalse(detector.patrolWindowOne(config),"Sin sincronización no se inserta ninguna omisión");
            assertTrue(created.isEmpty());

            insert("operator_shift_sync",tenantId,assignmentWith);
            assertTrue(detector.patrolWindowOne(config),"Otra asignación sincronizada debe procesarse");
            assertEquals(1,created.size());
            Object[] saved=(Object[])em.createNativeQuery("select id,assignment_id from operator_shift_patrol_omission").getSingleResult();
            assertEquals(assignmentWith,saved[1]);
            insert("sanction",tenantId,"SYSTEM",saved[0]);

            insert("operator_shift_sync",tenantId,assignmentWithout);
            assertTrue(detector.patrolWindowOne(config),"Al sincronizarse, la asignación omitida puede procesarse");
            assertEquals(2,created.size());
            assertEquals(2,((Number)em.createNativeQuery("select count(*) from operator_shift_patrol_omission").getSingleResult()).intValue());
        });
    }
}
