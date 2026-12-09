package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.elytron.security.common.BcryptUtil;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static com.cajamarca.sgi.comando.operator.OperatorFixtures.PASSWORD;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Un Monitor de turno ve la Consola nacional: las alarmas de Pánico de todas las Compañías del país, no solo las de la
 * Compañía del puesto de Monitoreo donde tiene el turno. La alarma de esta prueba pertenece a otra Compañía.
 *
 * <p>La prueba crea todos sus datos (zona, región, dos Compañías, Punto, Puesto, turno de Monitoreo, plan publicado y el
 * vínculo del usuario MONITOR) para no depender de los datos sembrados de la base de pruebas.</p>
 */
@QuarkusTest
class MonitorPanicCompanyScopeTest {
    /** persona_id del monitorista de pruebas, el mismo que usa ObsintMonitorShift para el usuario "monitor". */
    private static final long MONITOR_PERSONA_ID = 990020L;

    @Inject EntityManager em;
    @Inject TenantContext tenant;

    final UUID zone = UUID.randomUUID(), region = UUID.randomUUID();
    /** Compañía del puesto de Monitoreo donde el monitor tiene el turno en curso. */
    final UUID shiftCompany = UUID.randomUUID();
    /** Compañía de la alarma: distinta a la del turno. */
    final UUID alarmCompany = UUID.randomUUID();
    final UUID client = UUID.randomUUID(), service = UUID.randomUUID();
    final UUID point = UUID.randomUUID(), post = UUID.randomUUID(), panic = UUID.randomUUID();
    final UUID coordinationPost = UUID.randomUUID(), shift = UUID.randomUUID(), plan = UUID.randomUUID();
    final UUID monitorEmployee = UUID.randomUUID(), assignment = UUID.randomUUID();
    final String suffix = UUID.randomUUID().toString().substring(0, 8);
    final String monitorUser = "panic-monitor-" + suffix, companyUser = "panic-coord-" + suffix;

    @BeforeEach void fixture() {
        UUID country = tenant.instanceCountryId();
        String hash = BcryptUtil.bcryptHash(PASSWORD);
        QuarkusTransaction.requiringNew().run(() -> {
            insert("insert into territory_zone(id,instance_country_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',now(),now())",
                zone, country, "MPZ-" + suffix);
            insert("insert into territory_region(id,instance_country_id,zone_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?4,?4,'ACTIVE',now(),now())",
                region, country, zone, "MPR-" + suffix);
            for (UUID company : new UUID[]{shiftCompany, alarmCompany})
                insert("""
                    insert into company(id,instance_country_id,code,name,status,region_id,zone_id,created_at,updated_at)
                    values(?1,?2,?3,?3,'ACTIVE',?4,?5,now(),now())""",
                    company, country, "MP-" + company.toString().substring(0, 8), region, zone);
            insert("insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE','TEST',now(),now())",
                client, country, "MPC-" + suffix);
            insert("""
                insert into service(id,instance_country_id,client_id,code,name,client_name,commercial_status,config_status,created_at,updated_at)
                values(?1,?2,?3,?4,?4,?4,'ACTIVE','TO_CONFIGURE',now(),now())""",
                service, country, client, "MPS-" + suffix);
            insert("""
                insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,status,operational_assignment_status,created_at,updated_at)
                values(?1,?2,?3,?4,?4,'Guayas','Guayaquil','Cliente ajeno',?5,'ACTIVE','ASSIGNED',now(),now())""",
                point, country, service, "MPP-" + suffix, alarmCompany);
            insert("""
                insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at)
                values(?1,?2,?3,?4,?4,'12H',1,'I','TO_CONFIGURE',now(),now())""",
                post, country, point, "MPPO-" + suffix);
            insert("""
                insert into operator_panic_alarm(id,instance_country_id,assignment_id,employee_id,company_id,point_id,post_id,username,triggered_at,status,created_at,updated_at)
                values(?1,?2,?3,?4,?5,?6,?7,'test',now(),'NEW',now(),now())""",
                panic, country, UUID.randomUUID(), UUID.randomUUID(), alarmCompany, point, post);

            // Turno en curso del monitorista en un puesto de Monitoreo de la otra Compañía, con el plan de la semana publicado.
            insert("""
                insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,shift_start_time,day_mask,status,updated_by_username,created_at,updated_at)
                values(?1,?2,?3,?4,?4,'MONITORING','24/7','6-2','06:00',127,'ACTIVE','test',now(),now())""",
                coordinationPost, country, shiftCompany, "MP-MON-" + suffix);
            insert("""
                insert into shift_occurrence(id,instance_country_id,coordination_post_id,starts_at,ends_at,required,created_at,updated_at)
                values(?1,?2,?3,now()-interval '2 hours',now()+interval '10 hours',true,now(),now())""",
                shift, country, coordinationPost);
            insert("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values(?1,?2,?3,date_trunc('week',now())::date,'PUBLISHED',now(),now())""",
                plan, country, shiftCompany);
            insert("""
                insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,persona_id,updated_from_source_at,created_at,updated_at)
                values(?1,?2,?3,?4,'Monitor de pruebas','Monitor','ACTIVE',?5,now(),now(),now())""",
                UUID.randomUUID(), country, monitorEmployee, shiftCompany, MONITOR_PERSONA_ID);
            insert("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values(?1,?2,?3,?4,?5,'PUBLISHED',now(),now())""",
                assignment, country, plan, shift, monitorEmployee);

            // Usuario MONITOR (sin IDENT) vinculado a esa persona: el turno se resuelve por operator_employee_binding.
            insert("insert into app_user(id,username,password_hash,roles,display_name,instance_country_id,active) values(?1,?2,?3,'MONITOR',?2,?4,true)",
                UUID.randomUUID(), monitorUser, hash, country);
            insert("insert into operator_employee_binding(instance_country_id,username,employee_id,active) values(?1,?2,?3,true)",
                country, monitorUser, monitorEmployee);
            // Usuario de Compañía con alcance solo a la Compañía del turno: no debe ver la alarma de la otra Compañía.
            insert("insert into app_user(id,username,password_hash,roles,display_name,instance_country_id,active) values(?1,?2,?3,'COORDINADOR_COMPANIA',?2,?4,true)",
                UUID.randomUUID(), companyUser, hash, country);
            insert("insert into user_operational_scope(id,instance_country_id,username,scope_type,scope_id,created_at,updated_at) values(?1,?2,?3,'COMPANY',?4,now(),now())",
                UUID.randomUUID(), country, companyUser, shiftCompany);
        });
    }

    @AfterEach void cleanup() {
        QuarkusTransaction.requiringNew().run(() -> {
            insert("delete from user_operational_scope where username=?1", companyUser);
            insert("delete from operator_employee_binding where username=?1", monitorUser);
            insert("delete from app_user where username in (?1,?2)", monitorUser, companyUser);
            insert("delete from operator_panic_alarm where id=?1", panic);
            insert("delete from operational_assignment where id=?1", assignment);
            insert("delete from assignment_plan where id=?1", plan);
            insert("delete from shift_occurrence where id=?1", shift);
            insert("delete from coordination_post where id=?1", coordinationPost);
            insert("delete from employee_operational_snapshot where employee_id=?1", monitorEmployee);
            insert("delete from post where id=?1", post);
            insert("delete from point where id=?1", point);
            insert("delete from company where id in (?1,?2)", shiftCompany, alarmCompany);
            insert("delete from service where id=?1", service);
            insert("delete from client where id=?1", client);
            insert("delete from territory_region where id=?1", region);
            insert("delete from territory_zone where id=?1", zone);
        });
    }

    @Test void monitorOnShiftSeesPanicAlarmsOfAnotherCompany() {
        assertNotEquals(shiftCompany, alarmCompany, "la alarma debe ser de una Compañía distinta a la del turno");

        as(monitorUser).get("/api/v1/operator/panics/page?limit=500").then().statusCode(200)
            .body("items.id", hasItem(panic.toString()))
            .body("items.companyId", hasItem(alarmCompany.toString()));

        as(monitorUser).get("/api/v1/operator/panics?since=" + Instant.now().minusSeconds(3600)).then().statusCode(200)
            .body("id", hasItem(panic.toString()))
            .body("companyId", hasItem(alarmCompany.toString()));
    }

    /** Contraste: un rol de Compañía con alcance solo a la Compañía del turno no ve la alarma de la otra Compañía. */
    @Test void companyRoleStillDoesNotSeeAnotherCompany() {
        as(companyUser).get("/api/v1/operator/panics/page?limit=500").then().statusCode(200)
            .body("items.id", empty()).body("total", is(0));
    }

    private void insert(String sql, Object... parameters) {
        var query = em.createNativeQuery(sql);
        for (int index = 0; index < parameters.length; index++) query.setParameter(index + 1, parameters[index]);
        query.executeUpdate();
    }
}
