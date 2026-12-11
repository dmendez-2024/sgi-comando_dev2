package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import com.cajamarca.sgi.comando.secelec.CameraSecretCipher;
import com.cajamarca.sgi.comando.security.TestIdentTokenVerifier;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

/**
 * API de lectura para SGI: Client Command Center (CR-SGI_COM-0001, interconexiones SGI_CCC_SGI_COM_0001…0009_v001) de punta a
 * punta por HTTP: token M2M, encabezados, alcance del usuario y las nueve interfaces IF01–IF09 con datos sembrados en
 * la base de pruebas. Cada prueba cita el criterio de aceptación del CR (§7) que verifica.
 *
 * <p>MediaMTX se reemplaza por un servidor HTTP local que acepta el registro de la cámara; la validación del video la
 * hace el mismo endpoint que usa MediaMTX ({@code /api/internal/video/auth}).</p>
 */
@QuarkusTest
@TestProfile(ClientApiHttpTest.Profile.class)
class ClientApiHttpTest {
    static final String VIDEO_BASE = "https://video.example.test/mediamtx";
    static final String MEDIA_BASE = "https://sgi.example/test";
    /** En {@link #headers}: {@link #get} lo cambia por la interconexión del servicio que se consulta. */
    static final String SERVICE_INTERCONNECTION = "<interconexion del servicio>";

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            String api = "http://127.0.0.1:" + FakeMediaMtx.port();
            Map<String, String> m = new HashMap<>();
            m.put("quarkus.scheduler.enabled", "false");
            m.put("sgi.video.mediamtx.api-url", api);
            m.put("%test.sgi.video.mediamtx.api-url", api);
            m.put("sgi.video.mediamtx.public-url", VIDEO_BASE);
            m.put("%test.sgi.video.mediamtx.public-url", VIDEO_BASE);
            // URL de video de vida corta para comprobar el rechazo al vencer sin esperar 10 minutos.
            m.put("sgi.client-api.video-url-ttl", "PT3S");
            return m;
        }
    }

    /** MediaMTX de prueba: no conoce ninguna ruta (404) y acepta registrarlas (200). */
    static final class FakeMediaMtx {
        static HttpServer server;
        static final Set<String> registered = ConcurrentHashMap.newKeySet();

        static synchronized int port() {
            if (server == null) {
                try {
                    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(e);
                }
                server.createContext("/", exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    exchange.getRequestBody().readAllBytes();
                    int status = 404;
                    String text = "{\"error\":\"path not found\"}";
                    if ("POST".equals(exchange.getRequestMethod()) && path.startsWith("/v3/config/paths/replace/")) {
                        registered.add(path.substring("/v3/config/paths/replace/".length()));
                        status = 200;
                        text = "{}";
                    } else if ("GET".equals(exchange.getRequestMethod()) && path.equals("/__registered")) {
                        // Solo para la prueba: rutas registradas (la prueba las lee por HTTP, sin compartir estado estático).
                        status = 200;
                        text = String.join("\n", registered);
                    }
                    byte[] body = text.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
                server.start();
            }
            return server.getAddress().getPort();
        }
    }

    /** PNG de 1×1 para la foto de la novedad y la imagen del plano. */
    static final byte[] PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject StorageService storage;
    @Inject CameraSecretCipher cipher;
    @Inject ClientMediaSigner signer;
    @ConfigProperty(name = "sgi.video.mediamtx.api-url") String mediaMtxApi;

    static final AtomicLong PERSONA = new AtomicLong(System.currentTimeMillis() * 1000 + new Random().nextInt(1000));
    static volatile boolean seeded;
    static UUID t, zoneNorth, zoneSouth, regionNorth, regionSouth, companyA, companyB, companyC, client1;
    static UUID p1, p2, p3, p5, po1, po2, po3, e1, e2, supervisor, plan;
    static UUID sh1, sh3, sh4, sh5, a1, a3;
    static UUID r1, r2, r3, r4, r5, ev1, ev2, ev3, evLog, evConsignment, stcReference;
    static UUID patrolDefinition, patrolExecution, consignmentCompliance;
    static UUID lr1, lr2, lr3, lr4, cam1, cam2, sensor, pkg1, pkg2;
    static long personaZone, personaCompany, personaWithoutScope;
    static String zoneNorthName, plate, cameraIp, cameraUser, cameraSecret;
    static Instant now, sh1Start, sh3Start, sh4Start, reliefStartedAt, reliefSubmittedAt, windowStart, windowEnd, consignmentAt;
    static Instant missedSlotStart, missedSlotEnd, pendingSlotStart, pendingSlotEnd;
    static int grace;

    @BeforeEach
    void seed() {
        if (seeded) return;
        synchronized (ClientApiHttpTest.class) {
            if (seeded) return;
            t = tenant.instanceCountryId();
            now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            grace = QuarkusTransaction.requiringNew().call(() -> NonComplianceResource.reliefGraceMinutes(em, t));
            QuarkusTransaction.requiringNew().run(this::fixture);
            storage.put(storage.evidenceBucket(), "ccc-test/" + ev1 + ".png", PNG, "image/png");
            seeded = true;
        }
    }

    private void fixture() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        // Territorio: Zona Norte (compañías A y C) y Zona Sur (compañía B).
        zoneNorthName = "Zona Norte " + s;
        zoneNorth = zone(zoneNorthName); zoneSouth = zone("Zona Sur " + s);
        regionNorth = region(zoneNorth); regionSouth = region(zoneSouth);
        companyA = company(zoneNorth, regionNorth, "Compañía Lima Norte " + s);
        companyB = company(zoneSouth, regionSouth, "Compañía Arequipa " + s);
        companyC = company(zoneNorth, regionNorth, "Compañía Trujillo " + s);
        e1 = employee(companyA, "Ana Pérez");
        e2 = employee(companyA, "Luis Soto");
        sql("update company set responsible_employee_id=?1 where id=?2", e2, companyA);

        // Cliente con puntos en las tres compañías; P3 inactivo no se ve nunca.
        client1 = UUID.randomUUID();
        sql("insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at) values(?1,?2,?3,?4,'ACTIVE','TEST',now(),now())",
            client1, t, client1.toString(), "Cliente CCC " + s);
        UUID service = UUID.randomUUID();
        sql("insert into service(id,instance_country_id,code,name,client_name,client_id,commercial_status,config_status,source_system,created_at,updated_at) values(?1,?2,?3,'Servicio CCC',?4,?5,'ACTIVE','TO_CONFIGURE','TEST',now(),now())",
            service, t, service.toString(), "Cliente CCC " + s, client1);
        p1 = point(service, companyA, "CCC-" + s + "-P1", "ACTIVE");
        p2 = point(service, companyB, "CCC-" + s + "-P2", "ACTIVE");
        p3 = point(service, companyA, "CCC-" + s + "-P3", "INACTIVE");
        p5 = point(service, companyC, "CCC-" + s + "-P5", "ACTIVE");
        po1 = post(p1, "CCC-" + s + "-01", "Garita principal");
        po3 = post(p1, "CCC-" + s + "-03", "Puerta de servicio");
        po2 = post(p2, "CCC-" + s + "-02", "Garita Arequipa");
        sql("""
            insert into post_operational_config(id,instance_country_id,post_id,post_type,description,ats_location_key,ats_location_label,
              skill_attendance,skill_access_control,skill_patrol,skill_judgement,skill_tactical,skill_bearing,skill_leadership,
              skill_customer_service,config_status,updated_by_username,latitude,longitude,ats_location_x,ats_location_y,created_at,updated_at)
            values(?1,?2,?3,'VIG','Garita principal','GARITA','Garita principal',2,2,2,2,2,2,2,2,'CONFIGURED','test',-12.0464,-77.0428,0.25,0.5,now(),now())
            """, UUID.randomUUID(), t, po1);
        sql("""
            insert into post_shift_template(id,instance_country_id,post_id,shift_code,shift_name,start_time,end_time,commercial_version,created_at,updated_at)
            values(?1,?2,?3,'D','Día','07:00','19:00','V1',now(),now())
            """, UUID.randomUUID(), t, po1);

        // Personas del CCC: director de la Zona Norte, coordinador de la compañía A y una persona sin alcance.
        personaZone = PERSONA.incrementAndGet();
        personaCompany = PERSONA.incrementAndGet();
        personaWithoutScope = PERSONA.incrementAndGet();
        grant(personaZone, "ZONE", zoneNorth);
        grant(personaCompany, "COMPANY", companyA);

        // Turnos vigentes en P1 (Ana con relevo registrado; Luis sin relevo) y en P2 (sin Agente); el siguiente relevo de P1.
        plan = UUID.randomUUID();
        sql("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,date_trunc('week',now())::date,'PUBLISHED',now(),now())",
            plan, t, companyA);
        sh1Start = now.minus(Duration.ofMinutes(30));
        sh3Start = now.minus(Duration.ofMinutes(grace + 60L));
        sh4Start = now.plus(Duration.ofHours(8));
        sh1 = shift(po1, sh1Start, now.plus(Duration.ofMinutes(450)), "Día");
        sh3 = shift(po3, sh3Start, now.plus(Duration.ofHours(5)), "Madrugada");
        sh4 = shift(po1, sh4Start, now.plus(Duration.ofHours(20)), "Noche");
        sh5 = shift(po2, now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(7)), "Día");
        a1 = assignment(sh1, e1);
        a3 = assignment(sh3, e2);
        supervision(s);
        reliefStartedAt = now.minus(Duration.ofMinutes(25));
        reliefSubmittedAt = now.minus(Duration.ofMinutes(24));
        sql("""
            insert into operator_relief_start(id,instance_country_id,assignment_id,shift_occurrence_id,employee_id,username,device_id,batch_id,
              correlation_id,started_at,payload_json,post_id)
            values(?1,?2,?3,?4,?5,'agente.ccc','device-ccc',?6,?7,?8,'{}',?9)
            """, UUID.randomUUID(), t, a1, sh1, e1, UUID.randomUUID(), UUID.randomUUID(), reliefStartedAt, po1);
        UUID reliefEvent = UUID.randomUUID();
        sql("insert into relief_event(id,instance_country_id,status,post_id,created_at,updated_at) values(?1,?2,'COMPLETED',?3,now(),now())",
            reliefEvent, t, po1);
        sql("""
            insert into operator_relief_submission(id,instance_country_id,assignment_id,employee_id,username,device_id,batch_id,correlation_id,
              payload_hash,payload_json,context_json,received_at)
            values(?1,?2,?3,?4,'agente.ccc','device-ccc',?5,?6,?7,'{}','{}',?8)
            """, reliefEvent, t, a1, e1, UUID.randomUUID(), UUID.randomUUID(), hash(), reliefSubmittedAt);

        // Novedades: R1 aprobada y enviada a STC (con foto), R2 pendiente (con foto), R3 de P2, R4 finalizada y R5 aprobada antiguas.
        r1 = UUID.randomUUID(); r2 = UUID.randomUUID(); r3 = UUID.randomUUID(); r4 = UUID.randomUUID(); r5 = UUID.randomUUID();
        Instant r1At = now.minus(Duration.ofHours(2));
        report(r1, p1, po1, a1, e1, "APPROVED", r1At, "Persona sospechosa en el cerco");
        stcReference = UUID.randomUUID();
        sql("update operator_operational_report set routing_target='STC', routing_status='CREATED', routing_reference_id=?2, stc_start_date=?3, subcategory='Intrusión' where id=?1",
            r1, "STC-" + stcReference, r1At.plus(Duration.ofMinutes(30)));
        decision(r1, "CONFIRM", "PENDING", "CONFIRMED", r1At.plus(Duration.ofMinutes(10)), e2);
        decision(r1, "APPROVE", "CONFIRMED", "APPROVED", r1At.plus(Duration.ofMinutes(20)), e2);
        report(r2, p1, po1, a1, e1, "PENDING", now.minus(Duration.ofHours(3)), "Luz quemada");
        report(r3, p2, po2, null, null, "APPROVED", now.minus(Duration.ofHours(1)), "Novedad en Arequipa");
        Instant r4At = now.minus(Duration.ofDays(40));
        report(r4, p1, po1, a1, e1, "FINALIZED", r4At, "Cerco dañado");
        sql("update operator_operational_report set routing_target='STC', routing_status='FINALIZED', routing_reference_id=?2, stc_start_date=?3, stc_end_date=?4 where id=?1",
            r4, "STC-" + UUID.randomUUID(), r4At.plus(Duration.ofHours(2)), r4At.plus(Duration.ofDays(2)));
        decision(r4, "APPROVE", "PENDING", "APPROVED", r4At.plus(Duration.ofHours(1)), e2);
        decision(r4, "FINALIZE", "APPROVED", "FINALIZED", r4At.plus(Duration.ofDays(2)), null);
        report(r5, p1, po1, a1, e1, "APPROVED", now.minus(Duration.ofDays(41)), "Vulnerabilidad abierta");
        decision(r5, "APPROVE", "PENDING", "APPROVED", now.minus(Duration.ofDays(41)).plus(Duration.ofHours(1)), e2);
        ev1 = evidence("OPERATIONAL_REPORT", r1, r1, r1At.plus(Duration.ofMinutes(1)), "ccc-test/" + UUID.randomUUID());
        sql("update evidence_object set object_key=?2 where id=?1", ev1, "ccc-test/" + ev1 + ".png");
        ev2 = evidence("OPERATIONAL_REPORT", r2, r2, now.minus(Duration.ofHours(3)), "ccc-test/pendiente.png");
        ev3 = evidence("OPERATIONAL_REPORT", r3, r3, now.minus(Duration.ofHours(1)), "ccc-test/arequipa.png");

        // Patrulla de P1 con 8 Hitos: ventana cerrada, 6 marcados y sin cerrar.
        patrolDefinition = UUID.randomUUID();
        sql("insert into patrol_definition(id,instance_country_id,point_id,name,structure_type,status,created_at,updated_at) values(?1,?2,?3,'Ronda perimetral','CLOSED','ACTIVO',now(),now())",
            patrolDefinition, t, p1);
        List<UUID> checkpoints = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            UUID c = UUID.randomUUID();
            checkpoints.add(c);
            sql("insert into patrol_checkpoint(id,instance_country_id,patrol_definition_id,sequence_no,name,ats_x,ats_y,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,?7,now(),now())",
                c, t, patrolDefinition, i, "Hito " + i, 0.1 * i, 0.9 - 0.1 * i);
        }
        UUID patrolPlan = UUID.randomUUID(), occurrence = UUID.randomUUID();
        sql("insert into patrol_plan(id,instance_country_id,patrol_definition_id,post_id,schedule_type,created_at,updated_at) values(?1,?2,?3,?4,'PROGRAMMED',now(),now())",
            patrolPlan, t, patrolDefinition, po1);
        windowStart = now.minus(Duration.ofMinutes(50));
        windowEnd = now.minus(Duration.ofMinutes(20));
        sql("insert into patrol_occurrence(id,instance_country_id,patrol_plan_id,status,window_start,window_end,created_at,updated_at) values(?1,?2,?3,'EN_CURSO',?4,?5,now(),now())",
            occurrence, t, patrolPlan, windowStart, windowEnd);
        patrolExecution = UUID.randomUUID();
        sql("""
            insert into patrol_execution(id,instance_country_id,patrol_plan_id,patrol_definition_id,occurrence_id,assignment_id,employee_id,
              started_at,result,created_at,updated_at)
            values(?1,?2,?3,?4,?5,?6,?7,?8,'EN_CURSO',now(),now())
            """, patrolExecution, t, patrolPlan, patrolDefinition, occurrence, a1, e1, now.minus(Duration.ofMinutes(48)));
        for (int i = 0; i < 6; i++)
            sql("insert into patrol_checkpoint_execution(id,instance_country_id,patrol_execution_id,checkpoint_id,result,validated_at,created_at) values(?1,?2,?3,?4,'CUMPLIDO',?5,now())",
                UUID.randomUUID(), t, patrolExecution, checkpoints.get(i), now.minus(Duration.ofMinutes(47 - i)));

        // Consigna de P1 cumplida con novedad y con foto.
        UUID protocol = UUID.randomUUID(), consignment = UUID.randomUUID(), consignmentEvidence = UUID.randomUUID();
        sql("insert into consignment_protocol(id,instance_country_id,series_id,point_id,code,name,status,version_no,updated_by_username,created_at,updated_at) values(?1,?2,?3,?4,?5,'Consignas del punto','ACTIVO',1,'test',now(),now())",
            protocol, t, UUID.randomUUID(), p1, "CP-" + s);
        sql("""
            insert into consignment(id,instance_country_id,protocol_id,code,point_id,post_id,title,instruction,priority,status,validity_type,
              application_type,created_at,updated_at)
            values(?1,?2,?3,?4,?5,?6,'Verificar puerta lateral','Revisar el candado de la puerta lateral','LOW','VIGENTE','PERMANENT','ALL_TIME',now(),now())
            """, consignment, t, protocol, "CNS-" + s, p1, po1);
        sql("insert into consignment_evidence(id,instance_country_id,consignment_id,sort_order,name,evidence_type,created_at,updated_at) values(?1,?2,?3,1,'Foto de la puerta','PHOTO',now(),now())",
            consignmentEvidence, t, consignment);
        consignmentCompliance = UUID.randomUUID();
        consignmentAt = now.minus(Duration.ofMinutes(40));
        sql("""
            insert into consignment_compliance(id,instance_country_id,protocol_id,consignment_id,assignment_id,employee_id,username,result,comment,
              payload_hash,payload_json,confirmed_at,executed_at)
            values(?1,?2,?3,?4,?5,?6,'agente.ccc','CON_NOVEDAD','Puerta lateral sin candado',?7,'{}',?8,?8)
            """, consignmentCompliance, t, protocol, consignment, a1, e1, hash(), consignmentAt);
        evConsignment = evidence("CONSIGNMENT_EVIDENCE", consignmentCompliance, consignmentEvidence, consignmentAt, "ccc-test/consigna.png");
        taskEvidence("CONSIGNMENT_EVIDENCE", consignmentEvidence, a1, consignmentAt, evConsignment);

        // Agenda sin registro de IF04. La consigna es de todo el Punto (scope POINT), así que también le toca a Luis (a3, Puerta de
        // servicio), que no la registró: sale pendiente hasta el fin de su turno. En su Puesto hay además dos patrullas programadas
        // sin iniciar: una cuya ventana ya terminó (no realizada) y otra que todavía no empieza (pendiente).
        ZoneId zone = countryZone();
        UUID patrolProtocol = UUID.randomUUID();
        sql("insert into patrol_protocol(id,instance_country_id,series_id,post_id,code,name,status,version_no,updated_by_username,created_at,updated_at) values(?1,?2,?3,?4,?5,'Rondas de servicio','ACTIVO',1,'test',now(),now())",
            patrolProtocol, t, UUID.randomUUID(), po3, "PP-" + s);
        sql("insert into patrol_protocol_post_scope(id,instance_country_id,protocol_id,post_id,created_at,updated_at) values(?1,?2,?3,?4,now(),now())",
            UUID.randomUUID(), t, patrolProtocol, po3);
        missedSlotStart = sh3Start.plus(Duration.ofMinutes(30));
        missedSlotEnd = sh3Start.plus(Duration.ofMinutes(60));
        pendingSlotStart = now.plus(Duration.ofMinutes(30));
        pendingSlotEnd = now.plus(Duration.ofMinutes(45));
        programmedPatrol(patrolProtocol, "Ronda de servicio", "RS-" + s, missedSlotStart, missedSlotEnd, zone);
        programmedPatrol(patrolProtocol, "Ronda de cierre", "RC-" + s, pendingSlotStart, pendingSlotEnd, zone);

        // Bitácora: protocolo PAX con roles semánticos, protocolo PAX sin roles, vehículo y un registro antiguo (REGISTERED).
        UUID paxRoles = logbookProtocol(po1, "PAX", "LBR-" + s), paxRolesAcc = accreditation(paxRoles, "Visitante");
        UUID fName = field(paxRoles, paxRolesAcc, 1, "Nombre completo", "TEXTO", "SUBJECT_NAME", "[]");
        UUID fDoc = field(paxRoles, paxRolesAcc, 2, "Documento", "DOCUMENTO", "IDENTITY_DOCUMENT",
            "[{\"code\":\"DNI\",\"label\":\"DNI\"},{\"code\":\"CE\",\"label\":\"Carné de extranjería\"}]");
        UUID fCompany = field(paxRoles, paxRolesAcc, 3, "Empresa", "TEXTO", "COMPANY", "[]");
        UUID fPhoto = field(paxRoles, paxRolesAcc, 4, "Foto", "IMAGEN", null, "[]");
        lr1 = logbookRecord(paxRoles, paxRolesAcc, "INSIDE", now.minus(Duration.ofMinutes(60)), values(
            fName, "María Quispe", fDoc, "DNI|45871236", fCompany, "Transportes Andinos SAC", fPhoto, "foto"));
        evLog = evidence("LOGBOOK_FIELD", lr1, fPhoto, now.minus(Duration.ofMinutes(60)), "ccc-test/bitacora.png");
        taskEvidence("LOGBOOK_FIELD", fPhoto, lr1, now.minus(Duration.ofMinutes(60)), evLog);

        UUID paxPlain = logbookProtocol(po1, "PAX", "LBP-" + s), paxPlainAcc = accreditation(paxPlain, "Proveedor");
        UUID gBadge = field(paxPlain, paxPlainAcc, 1, "Fotocheck", "TEXTO", null, "[]");
        UUID gName = field(paxPlain, paxPlainAcc, 2, "Nombre", "TEXTO", null, "[]");
        lr2 = logbookRecord(paxPlain, paxPlainAcc, "EXITED", now.minus(Duration.ofMinutes(120)), values(gBadge, "FC-99881", gName, "Pedro Ramos"));
        sql("update operator_logbook_record set exited_at=?2 where id=?1", lr2, now.minus(Duration.ofMinutes(90)));

        UUID vhl = logbookProtocol(po1, "VHL", "LBV-" + s), vhlAcc = accreditation(vhl, "Vehículo");
        UUID hPlate = field(vhl, vhlAcc, 1, "Placa", "TEXTO", null, "[]");
        plate = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
        UUID vehicle = UUID.randomUUID();
        sql("insert into logbook_vehicle(id,instance_country_id,plate,plate_normalized) values(?1,?2,?3,?3)", vehicle, t, plate);
        lr3 = logbookRecord(vhl, vhlAcc, "INSIDE", now.minus(Duration.ofMinutes(30)), values(hPlate, plate));
        sql("update operator_logbook_record set vehicle_id=?2 where id=?1", lr3, vehicle);
        lr4 = logbookRecord(paxPlain, paxPlainAcc, "REGISTERED", now.minus(Duration.ofHours(3)), values(gBadge, "FC-11111"));

        // Seguridad electrónica: cámara y sensor en P1, cámara en P2.
        cameraIp = "10.20.30.41";
        cameraUser = "visor-" + s;
        cameraSecret = "cam-" + UUID.randomUUID();
        cam1 = camera(p1, "CAM-01", cameraIp, cameraUser);
        cam2 = camera(p2, "CAM-02", "10.20.30.42", cameraUser);
        sensor = UUID.randomUUID();
        sql("insert into secelec_component(id,instance_country_id,point_id,family,component_type,code,name,status,updated_by,created_at,updated_at) values(?1,?2,?3,'PERIMETER','Sensor de cerco','SEN-01','Sensor cerco norte','ACTIVE','test',now(),now())",
            sensor, t, p1);

        // Plano ATS de P1: la revisión 1 ya no está vigente; la 2 sí.
        pkg1 = atsPackage(p1, 1, false);
        pkg2 = atsPackage(p1, 2, true);
    }

    // ---------- criterios 1 y 2: token M2M ----------
    @Test
    void rejectsMissingExpiredOrForeignServiceTokens() throws Exception {
        Map<String, String> h = headers("PRESIDENCIA", null);
        h.remove("Authorization");
        Response none = get(h, "/api/v1/client/points", Map.of());
        assertEquals(401, none.statusCode());
        assertEquals("Bearer", none.header("WWW-Authenticate"));
        assertEquals(h.get("X-Correlation-Id"), none.header("X-Correlation-Id"));
        assertEquals("no-store", none.header("Cache-Control"));
        assertEquals("v1", none.header("X-Contract-Version"));
        assertEquals("INVALID_SERVICE_TOKEN", json(none).path("code").asText());
        assertEquals(h.get("X-Correlation-Id"), json(none).path("correlationId").asText());
        assertAccess(h.get("X-Correlation-Id"), ClientApiResource.IF02, 401, "INVALID_SERVICE_TOKEN");

        assertUnauthorized("Bearer not-a-jwt");
        Map<String, Object> expired = serviceClaims();
        expired.put("exp", Instant.now().minus(Duration.ofHours(1)).getEpochSecond());
        assertUnauthorized(bearer(expired));
        Map<String, Object> otherAudience = serviceClaims();
        otherAudience.put("aud", "SGI_OPR");
        assertUnauthorized(bearer(otherAudience));
        Map<String, Object> withoutScope = serviceClaims();
        withoutScope.put("groups", List.of("SIC_RRMM_SGI_COM_0001"));
        assertUnauthorized(bearer(withoutScope));
        // Cada servicio es su propia interconexión: un token con solo la 0001 (novedades) no entra a los puntos (0002).
        Map<String, Object> onlyItems = serviceClaims();
        onlyItems.put("groups", List.of("SGI_CCC_SGI_COM_0001"));
        assertUnauthorized(bearer(onlyItems));
        Map<String, Object> otherProgram = serviceClaims();
        otherProgram.put("program_code", "SIC_RRMM");
        assertUnauthorized(bearer(otherProgram));
        Map<String, Object> userToken = serviceClaims();
        userToken.put("identity_id", "persona-1");
        assertUnauthorized(bearer(userToken));
    }

    private void assertUnauthorized(String authorization) throws Exception {
        Map<String, String> h = headers("PRESIDENCIA", null);
        h.put("Authorization", authorization);
        Response r = get(h, "/api/v1/client/points", Map.of());
        assertEquals(401, r.statusCode(), authorization);
        assertEquals("Bearer", r.header("WWW-Authenticate"));
        assertEquals("INVALID_SERVICE_TOKEN", json(r).path("code").asText());
    }

    // ---------- criterios 3 y 4: encabezados y correlación ----------
    @Test
    void validatesEcosystemAndUserHeaders() throws Exception {
        assertHeaderRejected("X-Correlation-Id", null, "INVALID_HEADER");
        assertHeaderRejected("X-Correlation-Id", "corto", "INVALID_HEADER");
        assertHeaderRejected("X-Interconnection-Id", null, "INVALID_HEADER");
        assertHeaderRejected("X-Interconnection-Id", "SIC_RRMM_SGI_COM_0001_v001", "UNKNOWN_INTERCONNECTION");
        // La interconexión de otro servicio del CCC tampoco sirve: /points es la 0002, no la 0001.
        assertHeaderRejected("X-Interconnection-Id", "SGI_CCC_SGI_COM_0001_v001", "UNKNOWN_INTERCONNECTION");
        assertHeaderRejected("X-Contract-Version", null, "INVALID_HEADER");
        assertHeaderRejected("X-Contract-Version", "v2", "UNSUPPORTED_CONTRACT_VERSION");
        assertHeaderRejected("X-Instance-Country-Id", null, "INVALID_HEADER");
        assertHeaderRejected("X-Instance-Country-Id", "PE", "INVALID_HEADER");
        assertHeaderRejected("X-User-Subject", null, "INVALID_HEADER");
        assertHeaderRejected("X-User-Role", "GERENTE", "INVALID_HEADER");
        assertHeaderRejected("X-User-Scope-Type", null, "INVALID_HEADER");
        assertHeaderRejected("X-User-Persona-Id", "abc", "INVALID_HEADER");
        assertHeaderRejected("X-User-Email", "sin-arroba", "INVALID_HEADER");

        // Sin X-Correlation-Id, Comando genera uno y lo devuelve.
        Map<String, String> h = headers("PRESIDENCIA", null);
        h.remove("X-Correlation-Id");
        Response generated = get(h, "/api/v1/client/points", Map.of("clientId", client1));
        assertEquals(400, generated.statusCode());
        assertTrue(generated.header("X-Correlation-Id").startsWith("com-"), generated.header("X-Correlation-Id"));

        // Los alias heredados de SGI_CLT (otro sistema, legado) ya no entran.
        Map<String, String> legacy = headers("PRESIDENCIA", null);
        legacy.put("X-Interconnection-Id", "SGI_CLT__SGI_COM__00001__V0001");
        assertEquals(400, get(legacy, "/api/v1/client/points", Map.of("clientId", client1)).statusCode());

        // La correlación vuelve en la respuesta y queda en el registro de consultas con el usuario.
        Map<String, String> ok = headers("PRESIDENCIA", null);
        String correlation = "ccc-corr-" + UUID.randomUUID();
        ok.put("X-Correlation-Id", correlation);
        Response r = get(ok, "/api/v1/client/points", Map.of("clientId", client1));
        assertEquals(200, r.statusCode());
        assertEquals(correlation, r.header("X-Correlation-Id"));
        assertEquals("v1", r.header("X-Contract-Version"));
        assertEquals("no-store", r.header("Cache-Control"));
        Object[] row = assertAccess(correlation, ClientApiResource.IF02, 200, null);
        assertEquals(ok.get("X-User-Subject"), row[2]);
        assertEquals("PRESIDENCIA", row[3]);
        assertEquals("usuario.ccc@example.test", row[4]);
        assertEquals("sgi-clt-api", row[5]);
        assertEquals(3, ((Number) row[6]).intValue(), "result_count = puntos devueltos");
    }

    private void assertHeaderRejected(String header, String value, String code) throws Exception {
        Map<String, String> h = headers("PRESIDENCIA", null);
        if (value == null) h.remove(header); else h.put(header, value);
        Response r = get(h, "/api/v1/client/points", Map.of());
        assertEquals(400, r.statusCode(), header + "=" + value);
        JsonNode body = json(r);
        assertEquals(code, body.path("code").asText(), header + "=" + value);
        List<String> fields = new ArrayList<>();
        body.path("fields").forEach(f -> fields.add(f.path("field").asText()));
        assertTrue(fields.contains(header), header + " en fields: " + fields);
    }

    // ---------- criterio 8: contexto del usuario ----------
    @Test
    void appliesTheUserContextBeforeAnyQuery() throws Exception {
        assertForbidden(headers("CLIENTE", null), "ROLE_NOT_ENABLED");
        assertForbidden(headers("DIRECTOR_ZONA", null), "SCOPE_MISMATCH");
        assertForbidden(headers("COORDINADOR_COMPANIA", personaWithoutScope), "SCOPE_MISMATCH");
        Map<String, String> zoneScope = headers("DIRECTOR_ZONA", personaZone);
        zoneScope.put("X-User-Scope-Type", "ZONE");
        assertForbidden(zoneScope, "SCOPE_MISMATCH");
        Map<String, String> otherScopeId = headers("PRESIDENCIA", null);
        otherScopeId.put("X-User-Scope-Id", UUID.randomUUID().toString());
        assertForbidden(otherScopeId, "SCOPE_MISMATCH");
        Map<String, String> otherInstance = headers("PRESIDENCIA", null);
        otherInstance.put("X-Instance-Country-Id", UUID.randomUUID().toString());
        assertForbidden(otherInstance, "INSTANCE_COUNTRY_MISMATCH");
    }

    private void assertForbidden(Map<String, String> h, String code) throws Exception {
        Response r = get(h, "/api/v1/client/points", Map.of());
        assertEquals(403, r.statusCode(), code);
        assertEquals(code, json(r).path("code").asText());
    }

    // ---------- criterios 5, 6, 7 y 19: IF02 por alcance ----------
    @Test
    void pointsFollowTheScopeOfEachRole() throws Exception {
        JsonNode national = ok(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("clientId", client1)));
        assertEquals(Set.of(p1, p2, p5), ids(national.path("items"), "id"), "PRESIDENCIA ve los puntos activos y asignados del cliente");
        assertEquals(3, national.path("total").asLong());
        assertEquals("PE", national.path("scope").path("type").asText());
        assertEquals("Todos los clientes", national.path("scope").path("label").asText());
        assertEquals(t.toString(), national.path("context").path("instanceCountryId").asText());

        JsonNode zone = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points", Map.of("clientId", client1)));
        assertEquals(Set.of(p1, p5), ids(zone.path("items"), "id"), "la Zona Norte ve las compañías A y C");
        assertEquals("ZONE", zone.path("scope").path("type").asText());
        assertEquals(zoneNorthName, zone.path("scope").path("label").asText());
        assertEquals(zoneNorth.toString(), zone.path("scope").path("id").asText());

        JsonNode company = ok(get(headers("COORDINADOR_COMPANIA", personaCompany), "/api/v1/client/points", Map.of("clientId", client1)));
        assertEquals(Set.of(p1), ids(company.path("items"), "id"), "la compañía A solo tiene P1 activo");
        assertEquals("COMPANY", company.path("scope").path("type").asText());

        // Detalle de P1: puestos, turno, posición en el plano, plano vigente y coordinador.
        JsonNode point = byId(zone.path("items"), "id", p1);
        assertEquals(client1.toString(), point.path("client").path("id").asText());
        assertEquals(companyA.toString(), point.path("company").path("id").asText());
        assertTrue(point.path("pointType").isNull(), "dato nuevo: null");
        assertEquals("POSTS_CENTROID", point.path("location").path("source").asText());
        assertEquals(-12.0464, point.path("location").path("latitude").asDouble(), 1e-9);
        assertEquals(List.of(po1, po3), orderedIds(point.path("posts"), "id"));
        JsonNode garita = point.path("posts").get(0);
        assertEquals("VIG", garita.path("postType").asText());
        assertEquals(0.25, garita.path("planPosition").path("x").asDouble(), 1e-9);
        assertEquals(0.5, garita.path("planPosition").path("y").asDouble(), 1e-9);
        assertEquals("07:00", garita.path("shifts").get(0).path("startTime").asText());
        assertEquals("19:00", garita.path("shifts").get(0).path("endTime").asText());
        assertEquals(127, garita.path("shifts").get(0).path("dayMask").asInt());
        assertTrue(point.path("posts").get(1).path("planPosition").isNull());
        assertEquals(pkg2.toString(), point.path("sitePlan").path("packageId").asText());
        assertEquals(2, point.path("sitePlan").path("revisionNo").asInt());
        assertEquals("Luis Soto", point.path("responsibles").path("coordinator").path("name").asText());
        assertEquals(e2.toString(), point.path("responsibles").path("coordinator").path("employeeId").asText());
        // Supervisor: el asignado al turno vigente del Puesto de Supervisión, no el responsable del punto (Ana, Agente).
        assertEquals("Marta Ríos", point.path("responsibles").path("supervisor").path("name").asText());
        assertEquals(supervisor.toString(), point.path("responsibles").path("supervisor").path("employeeId").asText());
        JsonNode noSupervisor = byId(zone.path("items"), "id", p5).path("responsibles").path("supervisor");
        assertTrue(noSupervisor.isNull() || noSupervisor.isMissingNode(), "P5 no está en ninguna Ruta de Supervisión: sin supervisor");

        // Paginación (criterio 17): total correcto, la última página trae el resto, size > 500 es 400.
        JsonNode first = ok(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("clientId", client1, "size", 2)));
        JsonNode last = ok(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("clientId", client1, "size", 2, "page", 1)));
        assertEquals(3, first.path("total").asLong());
        assertEquals(2, first.path("items").size());
        assertEquals(1, last.path("items").size());
        Set<UUID> all = new HashSet<>(ids(first.path("items"), "id"));
        all.addAll(ids(last.path("items"), "id"));
        assertEquals(Set.of(p1, p2, p5), all);
        assertInvalidParameter(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("size", 501)), "size");
        assertInvalidParameter(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("size", 0)), "size");
        assertInvalidParameter(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("page", -1)), "page");
        assertInvalidParameter(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("page", "uno")), "page");
        assertInvalidParameter(get(headers("PRESIDENCIA", null), "/api/v1/client/points", Map.of("clientId", "no-uuid")), "clientId");
    }

    // ---------- criterio 6: otro punto de otra zona es 404 en IF02–IF09 ----------
    @Test
    void aPointOutsideTheScopeIsNotFoundInEveryInterface() throws Exception {
        Map<String, Object> range = Map.of("pointId", p2, "from", now.minus(Duration.ofDays(1)).toString(), "to", now.plus(Duration.ofHours(1)).toString());
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points", Map.of("pointId", p2)));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/staffing", Map.of("pointId", p2)));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/orders", range));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records", range));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/security-components", Map.of("pointId", p2)));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/video/live-urls", Map.of("pointId", p2)));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + ev3 + "/url", Map.of()));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points/" + p2 + "/site-plan", Map.of()));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points", Map.of("pointId", p3)));
        // IF01 no define 404: un punto fuera del alcance da una página vacía.
        JsonNode items = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items", Map.of("pointId", p2)));
        assertEquals(0, items.path("total").asLong());
        assertTrue(items.path("items").isEmpty());
        // PRESIDENCIA sí ve P2.
        assertEquals(Set.of(r3), ids(ok(get(headers("PRESIDENCIA", null), "/api/v1/client/operational-items", Map.of("pointId", p2))).path("items"), "id"));
    }

    // ---------- criterios 9, 17 y 19: IF01 ----------
    @Test
    void operationalItemsAreOnlyApprovedOrFinalized() throws Exception {
        JsonNode page = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items", Map.of("pointId", p1)));
        assertEquals(List.of(r1, r4, r5), orderedIds(page.path("items"), "id"), "sin la pendiente, de la más reciente a la más antigua");
        assertEquals(3, page.path("total").asLong());

        JsonNode item = page.path("items").get(0);
        assertEquals("APPROVED", item.path("status").asText());
        assertEquals("INCIDENT", item.path("type").asText());
        assertEquals("Intrusión", item.path("subcategory").asText());
        assertEquals("HIGH", item.path("severity").asText());
        assertEquals(client1.toString(), item.path("clientId").asText());
        assertEquals(po1.toString(), item.path("postId").asText());
        assertEquals("Garita principal", item.path("postName").asText());
        assertEquals("STC", item.path("routing").path("target").asText());
        assertEquals("CREATED", item.path("routing").path("status").asText());
        assertEquals("STC-" + stcReference, item.path("routing").path("referenceId").asText());
        assertEquals("Ana Pérez", item.path("reporter").path("name").asText());
        assertEquals("SGI_OPERADOR_LOCAL", item.path("reporter").path("source").asText());
        assertEquals(0.25, item.path("planPosition").path("x").asDouble(), 1e-9);
        assertTrue(item.path("linkedComponentId").isNull(), "dato nuevo: null");
        assertEquals(List.of("REPORTED", "CONFIRMED", "APPROVED", "ROUTED_STC", "STC_STARTED"), actions(item.path("timeline")));
        assertEquals("Luis Soto", item.path("timeline").get(1).path("actorName").asText(), "el nombre del snapshot, nunca el usuario");
        assertEquals(1, item.path("evidence").size());
        assertEquals(ev1.toString(), item.path("evidence").get(0).path("evidenceId").asText());
        assertEquals("image/png", item.path("evidence").get(0).path("contentType").asText());
        assertNotNull(Instant.parse(item.path("approvedAt").asText()));

        JsonNode finalized = page.path("items").get(1);
        assertEquals("FINALIZED", finalized.path("status").asText());
        assertEquals(List.of("REPORTED", "APPROVED", "ROUTED_STC", "STC_STARTED", "FINALIZED"), actions(finalized.path("timeline")));
        assertEquals("STC", finalized.path("timeline").get(4).path("actorName").asText());
        assertFalse(finalized.path("finalizedAt").isNull());

        // status=PENDING no es un filtro válido.
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items", Map.of("status", "PENDING")), "status");
        assertEquals(List.of(r4), orderedIds(ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items",
            Map.of("pointId", p1, "status", "FINALIZED"))).path("items"), "id"));
        assertEquals(0, ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items",
            Map.of("pointId", p1, "type", "FINDING"))).path("total").asLong());

        // Rango: solo R1; con includeOpen también la aprobada antigua R5 (la finalizada antigua no).
        String from = now.minus(Duration.ofDays(7)).toString();
        assertEquals(List.of(r1), orderedIds(ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items",
            Map.of("pointId", p1, "from", from))).path("items"), "id"));
        assertEquals(List.of(r1, r5), orderedIds(ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items",
            Map.of("pointId", p1, "from", from, "includeOpen", "true"))).path("items"), "id"));
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items",
            Map.of("from", now.toString(), "to", now.minus(Duration.ofDays(1)).toString())), "to");

        // Paginación.
        JsonNode first = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items", Map.of("pointId", p1, "size", 2)));
        JsonNode second = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items", Map.of("pointId", p1, "size", 2, "page", 1)));
        assertEquals(List.of(r1, r4), orderedIds(first.path("items"), "id"));
        assertEquals(List.of(r5), orderedIds(second.path("items"), "id"));
        assertEquals(3, second.path("total").asLong());
    }

    // ---------- IF03 ----------
    @Test
    void staffingShowsPresenceVacanciesAndNextRelief() throws Exception {
        JsonNode page = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/staffing", Map.of("pointId", p1)));
        assertEquals(1, page.path("items").size());
        JsonNode point = page.path("items").get(0);
        assertEquals(p1.toString(), point.path("pointId").asText());
        assertEquals(2, point.path("required").asInt());
        assertEquals(2, point.path("assigned").asInt());
        assertEquals(1, point.path("present").asInt());
        JsonNode ana = byId(point.path("assignments"), "assignmentId", a1), luis = byId(point.path("assignments"), "assignmentId", a3);
        assertEquals("Ana Pérez", ana.path("employee").path("name").asText());
        assertEquals("PRESENT", ana.path("presence").asText());
        assertEquals(reliefStartedAt, Instant.parse(ana.path("presentSince").asText()));
        assertEquals("ON_PATROL", ana.path("activity").asText(), "tiene una patrulla abierta");
        assertEquals(reliefStartedAt, Instant.parse(ana.path("lastReportAt").asText()));
        assertEquals("ABSENT", luis.path("presence").asText(), "pasó la tolerancia sin registrar el relevo");
        assertEquals("UNKNOWN", luis.path("activity").asText());
        assertEquals(1, point.path("vacancies").size());
        assertEquals(po3.toString(), point.path("vacancies").get(0).path("postId").asText());
        assertEquals("ABSENT", point.path("vacancies").get(0).path("reason").asText());
        assertEquals(sh4Start, Instant.parse(point.path("nextRelief").path("at").asText()));
        assertEquals("Noche", point.path("nextRelief").path("shiftName").asText());

        JsonNode p2Staffing = ok(get(headers("PRESIDENCIA", null), "/api/v1/client/staffing", Map.of("pointId", p2))).path("items").get(0);
        assertEquals(1, p2Staffing.path("required").asInt());
        assertEquals(0, p2Staffing.path("assigned").asInt());
        assertEquals("UNASSIGNED", p2Staffing.path("vacancies").get(0).path("reason").asText());

        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/staffing", Map.of("at", "ayer")), "at");
    }

    @Test
    void monitorIsSharedEvenlyAmongThoseOnShiftUntilTheirShiftEnds() throws Exception {
        MonitorClient f = QuarkusTransaction.requiringNew().call(() -> monitorClient("Reparto"));
        Map<String, String> first = headers("PRESIDENCIA", null);

        // Nadie de turno: 200 sin monitorista (el CCC usa el monitorista fijo del Punto).
        JsonNode none = monitor(first, f);
        assertTrue(none.path("monitor").isNull(), none.toString());

        // Solo hay de turno uno de la Compañía que no es monitorista del Punto: respaldo COMPANY.
        UUID backup = QuarkusTransaction.requiringNew().call(() -> monitorOnShift(f, "Respaldo", false));
        JsonNode b = monitor(first, f);
        assertEquals(backup.toString(), b.path("monitor").path("employeeId").asText());
        assertEquals("COMPANY", b.path("source").asText());
        assertEquals(f.until().toString(), Instant.parse(b.path("until").asText()).toString());

        // Cuatro monitoristas del Punto de turno: el primer usuario conserva al suyo mientras siga de turno; cuatro usuarios
        // nuevos caen uno en cada monitorista y el quinto en uno de ellos, que pasa a tener dos.
        List<UUID> four = QuarkusTransaction.requiringNew().call(() ->
            List.of(monitorOnShift(f, "M1", true), monitorOnShift(f, "M2", true), monitorOnShift(f, "M3", true), monitorOnShift(f, "M4", true)));
        assertEquals(backup.toString(), monitor(first, f).path("monitor").path("employeeId").asText());
        Set<String> spread = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            JsonNode m = monitor(headers("PRESIDENCIA", null), f);
            assertEquals("POINT_MONITOR", m.path("source").asText());
            assertEquals(1, m.path("activeUsers").asInt(), m.toString());
            spread.add(m.path("monitor").path("employeeId").asText());
        }
        assertEquals(four.stream().map(UUID::toString).collect(java.util.stream.Collectors.toSet()), spread);
        Map<String, String> fifth = headers("PRESIDENCIA", null);
        JsonNode m5 = monitor(fifth, f);
        UUID taken = UUID.fromString(m5.path("monitor").path("employeeId").asText());
        assertTrue(four.contains(taken));
        assertEquals(2, m5.path("activeUsers").asInt());
        assertEquals(taken.toString(), monitor(fifth, f).path("monitor").path("employeeId").asText(), "mismo usuario, mismo monitorista");

        // El monitorista deja el turno antes de tiempo: se reparte otra vez a uno de los otros tres.
        QuarkusTransaction.requiringNew().run(() -> sql("update operational_assignment set status='REMOVED' where instance_country_id=?1 and employee_id=?2", t, taken));
        UUID again = UUID.fromString(monitor(fifth, f).path("monitor").path("employeeId").asText());
        assertNotEquals(taken, again);
        assertTrue(four.contains(again));
        assertEquals("OFF_SHIFT", QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select release_reason from client_monitor_assignment where instance_country_id=?1 and user_subject=?2 and employee_id=?3")
            .setParameter(1, t).setParameter(2, fifth.get("X-User-Subject")).setParameter(3, taken).getSingleResult()));

        // La asignación venció (terminó el turno con el que se dio): queda cerrada como SHIFT_ENDED y se da otra.
        QuarkusTransaction.requiringNew().run(() -> sql("update client_monitor_assignment set ends_at=now()-interval '1 minute' where instance_country_id=?1 and user_subject=?2 and released_at is null",
            t, fifth.get("X-User-Subject")));
        assertTrue(four.contains(UUID.fromString(monitor(fifth, f).path("monitor").path("employeeId").asText())));
        assertEquals(1L, ((Number) QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select count(*) from client_monitor_assignment where instance_country_id=?1 and user_subject=?2 and release_reason='SHIFT_ENDED'")
            .setParameter(1, t).setParameter(2, fifth.get("X-User-Subject")).getSingleResult())).longValue());

        // Un cliente fuera del alcance responde 404, como el resto de la API.
        assertEquals(404, get(headers("COORDINADOR_COMPANIA", personaCompany), "/api/v1/client/monitor", Map.of("clientId", f.client())).statusCode());
    }

    @Test
    void monitorDispatchKeepsTheLoadEvenWhenUsersLogInAtTheSameTime() throws Exception {
        MonitorClient f = QuarkusTransaction.requiringNew().call(() -> monitorClient("Concurrencia"));
        List<UUID> four = QuarkusTransaction.requiringNew().call(() ->
            List.of(monitorOnShift(f, "C1", true), monitorOnShift(f, "C2", true), monitorOnShift(f, "C3", true), monitorOnShift(f, "C4", true)));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            List<java.util.concurrent.Future<String>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Map<String, String> h = headers("PRESIDENCIA", null);
                calls.add(pool.submit(() -> monitor(h, f).path("monitor").path("employeeId").asText()));
            }
            Map<String, Integer> load = new HashMap<>();
            for (var c : calls) load.merge(c.get(), 1, Integer::sum);
            assertEquals(four.stream().map(UUID::toString).collect(java.util.stream.Collectors.toSet()), load.keySet());
            assertTrue(load.values().stream().allMatch(n -> n == 2), load.toString());
        } finally {
            pool.shutdownNow();
        }
    }

    record MonitorClient(UUID client, UUID company, UUID point, UUID post, Instant until) {}

    private JsonNode monitor(Map<String, String> headers, MonitorClient f) throws Exception {
        return ok(get(headers, "/api/v1/client/monitor", Map.of("clientId", f.client())));
    }

    /** Cliente con un Punto en una Compañía propia y su puesto de Monitoreo, sin nadie de turno. */
    private MonitorClient monitorClient(String label) {
        String s = UUID.randomUUID().toString().substring(0, 8);
        UUID company = company(zoneNorth, regionNorth, "Compañía " + label + " " + s), client = UUID.randomUUID(), service = UUID.randomUUID();
        sql("insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at) values(?1,?2,?3,?4,'ACTIVE','TEST',now(),now())",
            client, t, client.toString(), "Cliente " + label + " " + s);
        sql("insert into service(id,instance_country_id,code,name,client_name,client_id,commercial_status,config_status,source_system,created_at,updated_at) values(?1,?2,?3,'Servicio',?4,?5,'ACTIVE','TO_CONFIGURE','TEST',now(),now())",
            service, t, service.toString(), "Cliente " + label, client);
        UUID point = point(service, company, "MON-" + s, "ACTIVE"), post = UUID.randomUUID();
        sql("""
            insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,shift_start_time,
              day_mask,status,updated_by_username,created_at,updated_at)
            values(?1,?2,?3,?4,'Monitoreo','MONITORING','24/7','6-2','07:00',127,'ACTIVE','test',now(),now())
            """, post, t, company, "MON-" + s);
        return new MonitorClient(client, company, point, post, now.plus(Duration.ofHours(6)));
    }

    /** Monitorista de turno en el puesto de Monitoreo de la Compañía; {@code ofPoint}: además, monitorista del Punto. */
    private UUID monitorOnShift(MonitorClient f, String name, boolean ofPoint) {
        UUID employee = employee(f.company(), name), shift = UUID.randomUUID();
        sql("insert into shift_occurrence(id,instance_country_id,coordination_post_id,starts_at,ends_at,shift_name,required,created_at,updated_at) values(?1,?2,?3,?4,?5,'Día',true,now(),now())",
            shift, t, f.post(), now.minus(Duration.ofHours(2)), f.until());
        assignment(shift, employee);
        if (ofPoint) sql("insert into obsint_point_monitor(instance_country_id,point_id,employee_id,updated_by,updated_at) values(?1,?2,?3,'test',now())",
            t, f.point(), employee);
        return employee;
    }

    @Test
    void agentPhotoIsOnlyServedForAgentsWithAShiftAtThePoint() throws Exception {
        // Punto propio (no altera los conteos de P1): un Agente con turno en su puesto y otro sin turno.
        MonitorClient f = QuarkusTransaction.requiringNew().call(() -> monitorClient("Foto"));
        UUID[] people = QuarkusTransaction.requiringNew().call(() -> {
            UUID post = post(f.point(), "FOTO-" + UUID.randomUUID().toString().substring(0, 8), "Garita foto");
            UUID agent = employee(f.company(), "Agente con turno"), stranger = employee(f.company(), "Sin turno");
            assignment(shift(post, now.minus(Duration.ofHours(2)), now.plus(Duration.ofHours(6)), "Día"), agent);
            return new UUID[] {agent, stranger};
        });
        String base = "/api/v1/client/points/" + f.point() + "/responsibles/";
        // Sin turno en el Punto: 404 como cualquier persona ajena (nunca se consulta DHO).
        Response other = get(headers("PRESIDENCIA", null), base + people[1] + "/photo", Map.of());
        assertEquals(404, other.statusCode(), other.asString());
        assertEquals("NOT_FOUND", json(other).path("code").asText());
        // Con turno (no es responsable): pasa el control y, sin persona en DHO, responde sin foto.
        Response mine = get(headers("PRESIDENCIA", null), base + people[0] + "/photo", Map.of());
        assertEquals(404, mine.statusCode(), mine.asString());
        assertEquals("PHOTO_NOT_FOUND", json(mine).path("code").asText());
        // Fuera del alcance del usuario el Punto no existe.
        assertEquals("NOT_FOUND", json(get(headers("COORDINADOR_COMPANIA", personaCompany), base + people[0] + "/photo", Map.of()))
            .path("code").asText());
    }

    @Test
    void staffingCountsTheAgentsAssignedInTodaysShifts() throws Exception {
        // Día local fijo (dentro de 3 días), lejos de los turnos sembrados alrededor de `now`.
        ZoneId zone = QuarkusTransaction.requiringNew().call(this::countryZone);
        java.time.LocalDate day = now.atZone(zone).toLocalDate().plusDays(3);
        Instant d07 = day.atTime(7, 0).atZone(zone).toInstant(), d19 = day.atTime(19, 0).atZone(zone).toInstant();
        QuarkusTransaction.requiringNew().run(() -> {
            assignment(shift(po2, d07, d19, "Diurno"), e1);
            assignment(shift(po2, d19, d07.plus(Duration.ofDays(1)), "Nocturno"), e2);
            assignment(shift(po2, d19.minus(Duration.ofDays(1)), d07, "Nocturno"), e2);   // empezó ayer: no es de hoy
            shift(po2, d07, d19, "Diurno");                                                  // sin agente: no cuenta
        });

        JsonNode point = ok(get(headers("PRESIDENCIA", null), "/api/v1/client/staffing",
            Map.of("pointId", p2, "at", d07.plus(Duration.ofHours(3)).toString()))).path("items").get(0);
        assertEquals(2, point.path("assignedToday").asInt(), "diurno y nocturno de hoy, aunque el nocturno aún no empieza");
        assertEquals(1, point.path("assigned").asInt(), "assigned sigue siendo solo del turno vigente");
    }

    // ---------- criterios 13 y 14: IF04 ----------
    @Test
    void ordersCarryTheComplianceComputedByComando() throws Exception {
        Map<String, Object> q = Map.of("pointId", p1, "from", sh3Start.minus(Duration.ofHours(1)).toString(), "to", now.plus(Duration.ofHours(1)).toString());
        JsonNode page = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/orders", q));
        // Las filas de agenda (sin registro) traen un id derivado de asignación + patrulla/consigna + inicio de la ventana; se
        // ubican por título. La posición de la patrulla no realizada depende de la tolerancia del relevo de la base (grace).
        Map<String, JsonNode> byKey = new LinkedHashMap<>();
        List<Instant> scheduled = new ArrayList<>();
        page.path("items").forEach(i -> {
            String id = i.path("id").asText();
            boolean agenda = !id.startsWith("RELIEF:") && !id.equals("PATROL:" + patrolExecution) && !id.equals("CONSIGNMENT:" + consignmentCompliance);
            byKey.put(agenda ? i.path("type").asText() + ":<agenda>:" + i.path("title").asText() : id, i);
            scheduled.add(Instant.parse(i.path("scheduledAt").asText()));
        });
        assertEquals(Set.of("RELIEF:" + sh3, "RELIEF:" + sh1, "PATROL:" + patrolExecution, "CONSIGNMENT:" + consignmentCompliance,
            "CONSIGNMENT:<agenda>:Verificar puerta lateral", "PATROL:<agenda>:Ronda de servicio", "PATROL:<agenda>:Ronda de cierre"),
            byKey.keySet());
        assertEquals(scheduled.stream().sorted().toList(), scheduled, "ordenados por hora programada");
        assertEquals(7, page.path("total").asLong());

        // Agenda sin registro: lo pendiente y lo no realizado por el Agente también cuentan en el total del día.
        JsonNode pendingConsignment = byKey.get("CONSIGNMENT:<agenda>:Verificar puerta lateral");
        assertEquals("CONSIGNMENT", pendingConsignment.path("type").asText());
        assertEquals("PENDING", pendingConsignment.path("compliance").asText(), "consigna de todo el turno, todavía en plazo");
        assertEquals("Verificar puerta lateral", pendingConsignment.path("title").asText());
        assertEquals("Luis Soto", pendingConsignment.path("responsible").path("name").asText());
        assertEquals("Puerta de servicio", pendingConsignment.path("postName").asText());
        assertEquals(sh3Start, Instant.parse(pendingConsignment.path("scheduledAt").asText()));
        assertEquals(now.plus(Duration.ofHours(5)), Instant.parse(pendingConsignment.path("windowEndsAt").asText()), "vence al terminar el turno");
        assertTrue(pendingConsignment.path("executedAt").isNull() || pendingConsignment.path("executedAt").isMissingNode());

        JsonNode missedPatrol = byKey.get("PATROL:<agenda>:Ronda de servicio");
        assertEquals("PATROL", missedPatrol.path("type").asText());
        assertEquals("MISSED", missedPatrol.path("compliance").asText(), "ventana terminada sin iniciar la patrulla");
        assertEquals("Patrulla no realizada en su ventana.", missedPatrol.path("observation").asText());
        assertEquals("Ronda de servicio", missedPatrol.path("title").asText());
        assertEquals("Luis Soto", missedPatrol.path("responsible").path("name").asText());
        assertEquals(missedSlotStart, Instant.parse(missedPatrol.path("scheduledAt").asText()));
        assertEquals(missedSlotEnd, Instant.parse(missedPatrol.path("windowEndsAt").asText()));
        assertEquals("MISSING", missedPatrol.path("executionStatus").asText());

        JsonNode pendingPatrol = byKey.get("PATROL:<agenda>:Ronda de cierre");
        assertEquals("PENDING", pendingPatrol.path("compliance").asText(), "su ventana todavía no empieza");
        assertEquals("Ronda de cierre", pendingPatrol.path("title").asText());
        assertEquals(pendingSlotStart, Instant.parse(pendingPatrol.path("scheduledAt").asText()));
        assertEquals(pendingSlotEnd, Instant.parse(pendingPatrol.path("windowEndsAt").asText()));
        assertEquals("PENDING", pendingPatrol.path("executionStatus").asText());

        JsonNode missed = byKey.get("RELIEF:" + sh3);
        assertEquals("MISSED", missed.path("compliance").asText(), "relevo sin registro (criterio 14)");
        assertEquals("No registró el relevo al iniciar el turno.", missed.path("observation").asText());
        assertEquals("Relevo · Madrugada", missed.path("title").asText());
        assertEquals("Luis Soto", missed.path("responsible").path("name").asText());
        assertEquals(sh3Start.plus(Duration.ofMinutes(grace)), Instant.parse(missed.path("windowEndsAt").asText()));

        JsonNode patrol = byKey.get("PATROL:" + patrolExecution);
        assertEquals("PARTIAL", patrol.path("compliance").asText(), "6 de 8 Hitos al cerrar la ventana (criterio 13)");
        assertEquals(8, patrol.path("checkpoints").path("total").asInt());
        assertEquals(6, patrol.path("checkpoints").path("completed").asInt());
        assertEquals(6, patrol.path("checkpoints").path("readings").size());
        assertEquals("Hito 1", patrol.path("checkpoints").path("readings").get(0).path("name").asText());
        assertEquals("Patrulla sin cerrar al terminar su ventana · 2 puntos de control sin marcar.", patrol.path("observation").asText());
        assertEquals(windowStart, Instant.parse(patrol.path("scheduledAt").asText()));
        assertEquals(windowEnd, Instant.parse(patrol.path("windowEndsAt").asText()));
        assertEquals("Ronda perimetral", patrol.path("title").asText());
        // Columnas de la tabla de Consignas · Ejecuciones.
        assertTrue(patrol.path("pointName").asText().startsWith("Punto CCC-"), patrol.path("pointName").asText());
        assertEquals("Cliente CCC", patrol.path("clientName").asText());
        assertTrue(patrol.path("companyName").asText().startsWith("Compañía Lima Norte"), patrol.path("companyName").asText());
        assertEquals("Lima", patrol.path("city").asText());
        assertEquals("Garita principal", patrol.path("postName").asText());
        assertEquals(now.minus(Duration.ofMinutes(48)), Instant.parse(patrol.path("startedAt").asText()));
        assertEquals("IN_PROGRESS", patrol.path("executionStatus").asText(), "EN_CURSO → En curso, como en Consignas");
        assertEquals("6/8 hitos", patrol.path("progress").asText());
        assertEquals("OPERATIONAL_PLAN", patrol.path("origin").path("type").asText());

        JsonNode consignment = byKey.get("CONSIGNMENT:" + consignmentCompliance);
        assertEquals("COMPLIED", consignment.path("compliance").asText());
        assertEquals("Con novedad: Puerta lateral sin candado", consignment.path("observation").asText());
        assertEquals(consignmentAt, Instant.parse(consignment.path("executedAt").asText()));
        assertEquals(1, consignment.path("evidence").size());
        assertEquals(evConsignment.toString(), consignment.path("evidence").get(0).path("evidenceId").asText());

        JsonNode complied = byKey.get("RELIEF:" + sh1);
        assertEquals("COMPLIED", complied.path("compliance").asText());
        assertEquals(reliefSubmittedAt, Instant.parse(complied.path("executedAt").asText()));
        assertEquals("Ana Pérez", complied.path("responsible").path("name").asText());

        Map<String, Object> patrols = new HashMap<>(q);
        patrols.put("type", "PATROL");
        assertEquals(3, ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/orders", patrols)).path("total").asLong());
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/orders", Map.of("pointId", p1)), "from");
        Response tooLarge = get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/orders",
            Map.of("from", now.minus(Duration.ofDays(32)).toString(), "to", now.toString()));
        assertEquals(400, tooLarge.statusCode());
        assertEquals("RANGE_TOO_LARGE", json(tooLarge).path("code").asText());
    }

    /**
     * IF04 /orders/summary: los contadores del listado del CCC (evaluadas, cumplidas, relevo anterior y siguiente) calculados
     * en la base tienen que dar lo mismo que contar las órdenes de /orders una por una, como hacía el CCC.
     */
    @Test
    void ordersSummaryMatchesTheOrdersOneByOne() throws Exception {
        Map<String, String> h = headers("DIRECTOR_ZONA", personaZone);
        String from = sh3Start.minus(Duration.ofHours(1)).toString(), to = now.plus(Duration.ofHours(1)).toString();

        // Punto p1 (ver ordersCarryTheComplianceComputedByComando): relevos MISSED y COMPLIED, patrulla PARTIAL, consigna
        // COMPLIED y patrulla de agenda MISSED se evalúan (5); la consigna y la patrulla de agenda PENDING no. Cumplidas: 2.
        JsonNode one = ok(get(h, "/api/v1/client/orders/summary", Map.of("pointId", p1, "from", from, "to", to)));
        assertEquals(1, one.path("items").size());
        JsonNode s1 = one.path("items").get(0);
        assertEquals(p1.toString(), s1.path("pointId").asText());
        assertEquals(5, s1.path("evaluated").asInt());
        assertEquals(2, s1.path("complied").asInt());

        // Todo el alcance: el resumen contra /orders página a página, con la regla del CCC (PointSummary).
        JsonNode all = ok(get(h, "/api/v1/client/orders/summary", Map.of("from", from, "to", to)));
        Instant at = Instant.parse(all.path("now").asText());
        Map<String, int[]> counts = new TreeMap<>();
        Map<String, Instant> last = new HashMap<>(), next = new HashMap<>();
        Set<String> evaluated = Set.of("COMPLIED", "PARTIAL", "MISSED");
        for (int pg = 0; ; pg++) {
            JsonNode page = ok(get(h, "/api/v1/client/orders", Map.of("from", from, "to", to, "page", pg, "size", 200)));
            for (JsonNode o : page.path("items")) {
                String point = o.path("pointId").asText(), compliance = o.path("compliance").asText();
                int[] c = counts.computeIfAbsent(point, k -> new int[2]);
                if (evaluated.contains(compliance)) c[0]++;
                if ("COMPLIED".equals(compliance)) c[1]++;
                if ("RELIEF".equals(o.path("type").asText())) {
                    Instant t = Instant.parse(o.path("scheduledAt").asText());
                    if (t.isAfter(at)) next.merge(point, t, (a, b) -> a.isBefore(b) ? a : b);
                    else last.merge(point, t, (a, b) -> a.isAfter(b) ? a : b);
                }
            }
            if ((long) (pg + 1) * 200 >= page.path("total").asLong()) break;
        }
        Map<String, String> expected = new TreeMap<>(), actual = new TreeMap<>();
        counts.forEach((p, c) -> expected.put(p, c[0] + "/" + c[1] + " " + last.get(p) + " " + next.get(p)));
        all.path("items").forEach(s -> actual.put(s.path("pointId").asText(), s.path("evaluated").asInt() + "/"
            + s.path("complied").asInt() + " " + instantOrNull(s.path("lastReliefAt")) + " " + instantOrNull(s.path("nextReliefAt"))));
        assertEquals(expected, actual);
        assertEquals(all.path("items").size(), all.path("total").asLong());

        assertInvalidParameter(get(h, "/api/v1/client/orders/summary", Map.of("to", to)), "from");
        Response tooLarge = get(h, "/api/v1/client/orders/summary",
            Map.of("from", now.minus(Duration.ofDays(32)).toString(), "to", now.toString()));
        assertEquals("RANGE_TOO_LARGE", json(tooLarge).path("code").asText());
    }

    /**
     * IF01 /operational-items/summary: los contadores por Punto tienen que dar lo mismo que contar las novedades APPROVED
     * de /operational-items con las reglas del CCC (ComandoMapper.crit, noveltyType y sentToStc; PointSummary).
     */
    @Test
    void operationalItemsSummaryMatchesTheOpenItemsOneByOne() throws Exception {
        Set<String> stcSent = Set.of("SENT", "DELIVERED", "ACCEPTED", "IN_PROGRESS", "STARTED", "DONE", "COMPLETED");
        for (Map<String, String> h : List.of(headers("DIRECTOR_ZONA", personaZone), headers("PRESIDENCIA", null))) {
            Map<String, int[]> counts = new TreeMap<>();
            for (int pg = 0; ; pg++) {
                JsonNode page = ok(get(h, "/api/v1/client/operational-items", Map.of("status", "APPROVED", "page", pg, "size", 200)));
                for (JsonNode o : page.path("items")) {
                    int[] c = counts.computeIfAbsent(o.path("pointId").asText(), k -> new int[3]);
                    c[0]++;
                    String sev = o.path("severity").asText("").toUpperCase(java.util.Locale.ROOT);
                    if (!sev.equals("CRITICAL") && !sev.equals("HIGH")) continue;
                    c[1]++;
                    String type = o.path("type").asText("").toUpperCase(java.util.Locale.ROOT);
                    JsonNode rt = o.path("routing");
                    boolean stc = "STC".equalsIgnoreCase(rt.path("target").asText(""))
                        && (!rt.path("referenceId").isNull() && !rt.path("referenceId").isMissingNode()
                            || !rt.path("startedAt").isNull() && !rt.path("startedAt").isMissingNode()
                            || stcSent.contains(rt.path("status").asText("").toUpperCase(java.util.Locale.ROOT)));
                    if (!type.equals("FINDING") && !type.equals("VULNERABILITY") && !stc) c[2]++;
                }
                if ((long) (pg + 1) * 200 >= page.path("total").asLong()) break;
            }
            JsonNode all = ok(get(h, "/api/v1/client/operational-items/summary", Map.of()));
            Map<String, String> expected = new TreeMap<>(), actual = new TreeMap<>();
            counts.forEach((pt, c) -> expected.put(pt, c[0] + "/" + c[1] + "/" + c[2]));
            all.path("items").forEach(x -> actual.put(x.path("pointId").asText(),
                x.path("open").asInt() + "/" + x.path("critical").asInt() + "/" + x.path("criticalIncidentsNotRouted").asInt()));
            assertFalse(expected.isEmpty(), "el escenario tiene novedades abiertas");
            assertEquals(expected, actual);
            assertEquals(all.path("items").size(), all.path("total").asLong());
        }
        // Un Punto: solo sus novedades abiertas.
        JsonNode one = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items/summary", Map.of("pointId", p1)));
        // R1 y R5 abiertas y HIGH; R1 se envió a STC (referencia e inicio), R5 no: una alerta.
        assertEquals(1, one.path("items").size());
        JsonNode s1 = one.path("items").get(0);
        assertEquals(p1.toString(), s1.path("pointId").asText());
        assertEquals(List.of(2, 2, 1), List.of(s1.path("open").asInt(), s1.path("critical").asInt(),
            s1.path("criticalIncidentsNotRouted").asInt()));
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/operational-items/summary",
            Map.of("pointId", "no-es-uuid")), "pointId");
    }

    private static Instant instantOrNull(JsonNode n) {
        return n.isNull() || n.isMissingNode() ? null : Instant.parse(n.asText());
    }

    /**
     * IF05 /logbook-records/summary: por Punto, los registros del rango sin salida y los que ingresaron desde since tienen
     * que dar lo mismo que contar /logbook-records uno por uno, como hace el CCC (PointSummary: dentro e ingresos de hoy).
     */
    @Test
    void logbookSummaryMatchesTheRecordsOneByOne() throws Exception {
        String from = now.minus(Duration.ofDays(7)).toString(), to = now.plus(Duration.ofMinutes(1)).toString();
        Instant since = now.minus(Duration.ofHours(2));
        for (Map<String, String> h : List.of(headers("DIRECTOR_ZONA", personaZone), headers("PRESIDENCIA", null))) {
            Map<String, int[]> counts = new TreeMap<>();
            for (int pg = 0; ; pg++) {
                JsonNode page = ok(get(h, "/api/v1/client/logbook-records", Map.of("from", from, "to", to, "page", pg, "size", 200)));
                for (JsonNode b : page.path("items")) {
                    int[] c = counts.computeIfAbsent(b.path("pointId").asText(), k -> new int[2]);
                    if (b.path("exitedAt").isNull() || b.path("exitedAt").isMissingNode()) c[0]++;
                    if (!Instant.parse(b.path("enteredAt").asText()).isBefore(since)) c[1]++;
                }
                if ((long) (pg + 1) * 200 >= page.path("total").asLong()) break;
            }
            JsonNode all = ok(get(h, "/api/v1/client/logbook-records/summary", Map.of("from", from, "to", to, "since", since.toString())));
            Map<String, String> expected = new TreeMap<>(), actual = new TreeMap<>();
            counts.forEach((pt, c) -> expected.put(pt, c[0] + "/" + c[1]));
            all.path("items").forEach(x -> actual.put(x.path("pointId").asText(), x.path("inside").asInt() + "/" + x.path("enteredSince").asInt()));
            assertFalse(expected.isEmpty(), "el escenario tiene registros de bitácora");
            assertEquals(expected, actual);
            assertEquals(all.path("items").size(), all.path("total").asLong());
        }
        // Sin since cuenta desde from: enteredSince = todos los registros del rango del Punto.
        JsonNode one = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records/summary",
            Map.of("pointId", p1, "from", from, "to", to)));
        long totalP1 = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records",
            Map.of("pointId", p1, "from", from, "to", to))).path("total").asLong();
        assertEquals(totalP1, one.path("items").get(0).path("enteredSince").asLong());
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records/summary",
            Map.of("to", to)), "from");
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records/summary",
            Map.of("from", from, "to", to, "since", "ayer")), "since");
    }

    // ---------- criterios 15 y 16: IF05 ----------
    @Test
    void logbookRecordsUseTheSemanticRolesOfTheProtocol() throws Exception {
        Map<String, Object> q = Map.of("pointId", p1, "from", now.minus(Duration.ofHours(6)).toString(), "to", now.plus(Duration.ofHours(1)).toString());
        JsonNode page = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records", q));
        assertEquals(List.of(lr3, lr1, lr2), orderedIds(page.path("items"), "id"), "del más reciente al más antiguo, sin el REGISTERED heredado");
        assertFalse(ids(page.path("items"), "id").contains(lr4));

        JsonNode withRoles = page.path("items").get(1);
        assertEquals("PAX", withRoles.path("objectType").asText());
        assertEquals("INSIDE", withRoles.path("status").asText());
        assertEquals("María Quispe", withRoles.path("subjectName").asText());
        assertEquals("Transportes Andinos SAC", withRoles.path("company").asText());
        assertEquals("DNI", withRoles.path("document").path("type").asText());
        assertEquals("DNI", withRoles.path("document").path("label").asText());
        assertEquals("••••1236", withRoles.path("document").path("number").asText());
        assertTrue(withRoles.path("document").path("masked").asBoolean());
        assertFalse(json(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records", q)).toString().contains("45871236"),
            "el número completo del DNI nunca sale");
        assertEquals("Ana Pérez", withRoles.path("registeredBy").path("name").asText());
        assertEquals(1, withRoles.path("evidence").size());
        assertEquals(evLog.toString(), withRoles.path("evidence").get(0).path("evidenceId").asText());

        JsonNode withoutRoles = page.path("items").get(2);
        assertTrue(withoutRoles.path("subjectName").isNull(), "sin roles: null");
        assertTrue(withoutRoles.path("company").isNull(), "sin roles: null");
        assertEquals("EXITED", withoutRoles.path("status").asText());
        assertFalse(withoutRoles.path("exitedAt").isNull());
        assertEquals("CREDENCIAL", withoutRoles.path("document").path("type").asText(), "regla del identificador de Comando");
        assertEquals("Fotocheck", withoutRoles.path("document").path("label").asText());
        assertEquals("••••9881", withoutRoles.path("document").path("number").asText());

        JsonNode vehicle = page.path("items").get(0);
        assertEquals("VHL", vehicle.path("objectType").asText());
        assertEquals(plate, vehicle.path("vehiclePlate").asText());
        assertEquals("PLACA", vehicle.path("document").path("type").asText());
        assertEquals(plate, vehicle.path("document").path("number").asText());
        assertFalse(vehicle.path("document").path("masked").asBoolean());

        Map<String, Object> vhl = new HashMap<>(q);
        vhl.put("objectType", "vhl");
        assertEquals(List.of(lr3), orderedIds(ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records", vhl)).path("items"), "id"));
        Map<String, Object> exited = new HashMap<>(q);
        exited.put("status", "EXITED");
        assertEquals(List.of(lr2), orderedIds(ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records", exited)).path("items"), "id"));
        Response tooLarge = get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records",
            Map.of("from", now.minus(Duration.ofDays(31)).minusSeconds(1).toString(), "to", now.toString()));
        assertEquals(400, tooLarge.statusCode());
        assertEquals("RANGE_TOO_LARGE", json(tooLarge).path("code").asText(), "criterio 15");
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/logbook-records",
            Map.of("from", now.minus(Duration.ofDays(1)).toString(), "to", now.toString(), "objectType", "MASCOTA")), "objectType");
    }

    // ---------- criterios 10 y 19: IF06 ----------
    @Test
    void securityComponentsNeverExposeConnectionData() throws Exception {
        Response r = get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/security-components", Map.of("pointId", p1));
        JsonNode page = ok(r);
        assertEquals(List.of(sensor, cam1), orderedIds(page.path("items"), "id"));
        JsonNode camera = page.path("items").get(1);
        assertEquals("VIDEO", camera.path("family").asText());
        assertEquals("FIXED", camera.path("cameraKind").asText());
        assertEquals("Hikvision", camera.path("brand").asText());
        assertEquals("ACTIVE", camera.path("adminStatus").asText());
        assertTrue(camera.path("streamingEnabled").asBoolean());
        assertEquals("UNKNOWN", camera.path("connectivity").path("status").asText(), "dato nuevo");
        assertTrue(camera.path("planPosition").isNull(), "dato nuevo");
        assertTrue(camera.path("openVulnerability").isNull(), "dato nuevo");
        assertEquals(-12.0465, camera.path("geo").path("latitude").asDouble(), 1e-9);
        assertTrue(page.path("items").get(0).path("cameraKind").isNull());

        String body = r.asString();
        for (String forbidden : List.of("\"ip\"", "\"port\"", "\"username\"", "\"password", "\"streamUrl\"", "\"stream_url\"",
                "\"rtspPath\"", "\"rtsp_path\"", "\"observations\"", cameraIp, cameraUser, cameraSecret, "rtsp://"))
            assertFalse(body.contains(forbidden), "IF06 no debe contener " + forbidden);

        assertEquals(List.of(cam1), orderedIds(ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/security-components",
            Map.of("pointId", p1, "family", "video"))).path("items"), "id"));
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/security-components", Map.of("family", "DRON")), "family");
    }

    // ---------- criterio 11: IF07 ----------
    @Test
    void liveVideoUrlsOpenOnlyTheirCameraAndExpire() throws Exception {
        Instant asked = Instant.now();
        Response r = get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/video/live-urls", Map.of("pointId", p1));
        JsonNode page = ok(r);
        assertEquals(1, page.path("items").size());
        JsonNode stream = page.path("items").get(0);
        assertEquals(cam1.toString(), stream.path("componentId").asText());
        assertEquals(p1.toString(), stream.path("pointId").asText());
        assertEquals("CAM-01", stream.path("code").asText());
        assertEquals("HLS", stream.path("protocol").asText());
        String url = stream.path("liveUrl").asText();
        assertTrue(url.startsWith(VIDEO_BASE + "/live/cam-") && url.contains("/index.m3u8?token="), url);
        for (String forbidden : List.of(cameraIp, cameraUser, cameraSecret, "rtsp://"))
            assertFalse(r.asString().contains(forbidden), "IF07 no debe contener " + forbidden);
        Instant expires = Instant.parse(stream.path("expiresAt").asText());
        assertFalse(expires.isAfter(asked.plus(Duration.ofMinutes(10))), "máximo 10 minutos");

        String path = url.substring(VIDEO_BASE.length() + 1, url.indexOf("/index.m3u8"));
        String token = url.substring(url.indexOf("token=") + "token=".length());
        String registered = given().baseUri(mediaMtxApi).when().get("/__registered").asString();
        assertTrue(Arrays.asList(registered.split("\n")).contains(path), "Comando registró la cámara en MediaMTX: " + registered);
        assertEquals(Long.toString(expires.getEpochSecond()), token.substring(0, token.indexOf('.')), "el permiso vence con expiresAt");
        assertEquals(200, videoAuth(path, token), "la URL abre antes de vencer");
        assertEquals(401, videoAuth("live/cam-otra-camara", token), "la URL no abre otra cámara");

        // Componentes que no son cámara del alcance: 404.
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/video/live-urls", Map.of("componentId", sensor)));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/video/live-urls", Map.of("componentId", cam2)));
        assertEquals(1, ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/video/live-urls", Map.of("componentId", cam1))).path("items").size());

        // La URL deja de abrir después de expiresAt (el perfil de prueba la emite con 3 segundos).
        while (Instant.now().getEpochSecond() <= expires.getEpochSecond()) Thread.sleep(250);
        assertEquals(401, videoAuth(path, token), "la URL vencida se rechaza");
    }

    private static int videoAuth(String path, String token) {
        Map<String, Object> body = new HashMap<>(Map.of("action", "read", "path", path, "protocol", "hls", "ip", "172.18.0.1",
            "user", "", "password", "", "query", "token=" + token));
        return given().contentType(ContentType.JSON).body(body).post("/api/internal/video/auth").statusCode();
    }

    // ---------- criterio 12: IF08 ----------
    @Test
    void evidenceUrlsAreScopedSignedAndShortLived() throws Exception {
        Instant asked = Instant.now();
        JsonNode media = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + ev1 + "/url", Map.of()));
        assertEquals(ev1.toString(), media.path("evidenceId").asText());
        assertEquals("image/png", media.path("contentType").asText());
        assertEquals(PNG.length, media.path("sizeBytes").asLong());
        assertEquals(sha256(PNG), media.path("sha256").asText());
        Instant expires = Instant.parse(media.path("expiresAt").asText());
        assertFalse(expires.isAfter(asked.plus(Duration.ofMinutes(5))), "máximo 5 minutos");
        String url = media.path("url").asText();
        assertTrue(url.startsWith(MEDIA_BASE + "/api/v1/client/media/evidence/" + ev1 + "?"), url);
        assertFalse(url.contains("sgi-evidence") || url.contains("ccc-test/"), "ni el bucket ni la clave de MinIO salen");

        Response file = download(url);
        assertEquals(200, file.statusCode());
        assertArrayEquals(PNG, file.asByteArray());
        assertTrue(file.contentType().startsWith("image/png"));
        assertEquals("no-store", file.header("Cache-Control"));
        assertEquals("nosniff", file.header("X-Content-Type-Options"));
        assertTrue(file.header("Content-Security-Policy").contains("sandbox"));
        assertEquals(404, download(url.replaceAll("sig=[^&]+", "sig=alterada")).statusCode(), "firma alterada");
        assertEquals(404, download(signer.url(ClientMediaSigner.EVIDENCE, ev1, "otro", Instant.now().minusSeconds(5))).statusCode(), "vencida");
        assertEquals(404, download(signer.url(ClientMediaSigner.EVIDENCE, ev1, "otro", Instant.now().plus(Duration.ofHours(2)))).statusCode(),
            "un vencimiento más largo que el permitido no sirve");
        assertEquals(404, download(url.replace(ev1.toString(), ev2.toString())).statusCode(), "la firma es de un archivo");

        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + ev2 + "/url", Map.of()));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + ev3 + "/url", Map.of()));
        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + UUID.randomUUID() + "/url", Map.of()));
        assertEquals(200, get(headers("PRESIDENCIA", null), "/api/v1/client/evidence/" + ev3 + "/url", Map.of()).statusCode());
        assertEquals(200, get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + evLog + "/url", Map.of()).statusCode(),
            "foto de Bitácora del alcance");
        assertEquals(200, get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/" + evConsignment + "/url", Map.of()).statusCode(),
            "foto de Consigna del alcance");
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/evidence/no-uuid/url", Map.of()), "evidenceId");
    }

    // ---------- criterio 18: IF09 ----------
    @Test
    void sitePlanIsTheCurrentRevisionWithNormalizedLayers() throws Exception {
        JsonNode plan = ok(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points/" + p1 + "/site-plan", Map.of()));
        assertEquals(p1.toString(), plan.path("pointId").asText());
        assertEquals(pkg2.toString(), plan.path("packageId").asText());
        assertEquals(2, plan.path("revisionNo").asInt(), "revisión vigente, no la 1");
        assertEquals("image/png", plan.path("contentType").asText());
        assertEquals(sha256(PNG), plan.path("imageSha256").asText());
        assertTrue(plan.path("metersPerPixel").isNull(), "dato nuevo");
        assertTrue(plan.path("layers").path("perimeter").isEmpty());
        assertTrue(plan.path("layers").path("cameras").isEmpty());
        JsonNode anchors = plan.path("layers").path("anchors");
        assertEquals(1, anchors.size());
        assertEquals(po1.toString(), anchors.get(0).path("postId").asText());
        JsonNode routes = plan.path("layers").path("patrolRoutes");
        assertEquals(1, routes.size());
        assertEquals(patrolDefinition.toString(), routes.get(0).path("patrolDefinitionId").asText());
        assertEquals(8, routes.get(0).path("checkpoints").size());
        List<JsonNode> points = new ArrayList<>();
        anchors.forEach(points::add);
        routes.get(0).path("checkpoints").forEach(points::add);
        for (JsonNode p : points) {
            assertTrue(p.path("x").asDouble() >= 0 && p.path("x").asDouble() <= 1, p.toString());
            assertTrue(p.path("y").asDouble() >= 0 && p.path("y").asDouble() <= 1, p.toString());
        }

        Response image = download(plan.path("imageUrl").asText());
        assertEquals(200, image.statusCode());
        assertArrayEquals(PNG, image.asByteArray());
        assertEquals(404, download(plan.path("imageUrl").asText().replace(pkg2.toString(), pkg1.toString())).statusCode());

        assertNotFound(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points/" + p5 + "/site-plan", Map.of()));
        assertInvalidParameter(get(headers("DIRECTOR_ZONA", personaZone), "/api/v1/client/points/no-uuid/site-plan", Map.of()), "pointId");
    }

    // ---------- límite por usuario ----------
    @Test
    void limitsQueriesPerUser() throws Exception {
        Map<String, String> h = headers("CLIENTE", null);
        for (int i = 0; i < 120; i++) assertEquals(403, get(h, "/api/v1/client/points", Map.of()).statusCode());
        Response limited = get(h, "/api/v1/client/points", Map.of());
        assertEquals(429, limited.statusCode());
        assertEquals("RATE_LIMITED", json(limited).path("code").asText());
        assertTrue(Integer.parseInt(limited.header("Retry-After")) >= 1);
        assertEquals(403, get(headers("CLIENTE", null), "/api/v1/client/points", Map.of()).statusCode(), "el límite es por usuario");
    }

    // ---------- utilidades HTTP ----------
    static Map<String, Object> serviceClaims() {
        Map<String, Object> c = new HashMap<>();
        c.put("aud", "SGI_COM");
        c.put("exp", Instant.now().plus(Duration.ofMinutes(10)).getEpochSecond());
        c.put("client_id", "sgi-clt-api");
        c.put("program_code", "SGI_CCC");
        c.put("groups", List.of("SGI_CCC_SGI_COM_0001", "SGI_CCC_SGI_COM_0002", "SGI_CCC_SGI_COM_0003",
            "SGI_CCC_SGI_COM_0004", "SGI_CCC_SGI_COM_0005", "SGI_CCC_SGI_COM_0006", "SGI_CCC_SGI_COM_0007",
            "SGI_CCC_SGI_COM_0008", "SGI_CCC_SGI_COM_0009", "SGI_CCC_SGI_COM_0016"));
        return c;
    }

    static String bearer(Map<String, Object> claims) {
        return "Bearer " + TestIdentTokenVerifier.token(claims);
    }

    /** Encabezados de una consulta válida del CCC; un X-User-Subject distinto por consulta. */
    private Map<String, String> headers(String role, Long persona) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Authorization", bearer(serviceClaims()));
        h.put("X-Correlation-Id", "ccc-" + UUID.randomUUID());
        h.put("X-Interconnection-Id", SERVICE_INTERCONNECTION);
        h.put("X-Contract-Version", "v1");
        h.put("X-Instance-Country-Id", t.toString());
        h.put("X-User-Subject", "sub-" + UUID.randomUUID());
        h.put("X-User-Email", "usuario.ccc@example.test");
        h.put("X-User-Role", role);
        h.put("X-User-Scope-Type", "PE");
        h.put("X-User-Scope-Id", t.toString());
        if (persona != null) h.put("X-User-Persona-Id", String.valueOf(persona));
        return h;
    }

    private static Response get(Map<String, String> headers, String path, Map<String, ?> query) {
        Map<String, String> h = new LinkedHashMap<>(headers);
        if (SERVICE_INTERCONNECTION.equals(h.get("X-Interconnection-Id"))) h.put("X-Interconnection-Id", interconnectionFor(path));
        return given().headers(h).queryParams(query).when().get(path);
    }

    /** Interconexión de CORE del servicio que atiende la ruta. */
    static String interconnectionFor(String path) {
        String p = path.substring("/api/v1/client".length());
        if (p.startsWith("/operational-items")) return ClientApiResource.IF01;
        if (p.startsWith("/points/") && p.endsWith("/site-plan")) return ClientApiResource.IF09;
        if (p.startsWith("/points")) return ClientApiResource.IF02;
        if (p.startsWith("/staffing")) return ClientApiResource.IF03;
        if (p.startsWith("/orders")) return ClientApiResource.IF04;
        if (p.startsWith("/logbook-records")) return ClientApiResource.IF05;
        if (p.startsWith("/security-components")) return ClientApiResource.IF06;
        if (p.startsWith("/video/live-urls")) return ClientApiResource.IF07;
        if (p.startsWith("/evidence/")) return ClientApiResource.IF08;
        if (p.startsWith("/monitor")) return com.cajamarca.sgi.comando.interconnections.InterconnectionIds.CCC_MONITOR_ASSIGNMENT;
        throw new IllegalArgumentException("Ruta sin interconexión: " + path);
    }

    /** GET de una URL firmada de Comando (base pública de pruebas https://sgi.example/test). */
    private static Response download(String url) {
        assertTrue(url.startsWith(MEDIA_BASE), url);
        return given().urlEncodingEnabled(false).when().get(url.substring(MEDIA_BASE.length()));
    }

    private JsonNode json(Response r) throws Exception {
        return mapper.readTree(r.asString());
    }

    private JsonNode ok(Response r) throws Exception {
        assertEquals(200, r.statusCode(), r.asString());
        assertEquals("v1", r.header("X-Contract-Version"));
        assertEquals("no-store", r.header("Cache-Control"));
        return json(r);
    }

    private void assertNotFound(Response r) throws Exception {
        assertEquals(404, r.statusCode(), r.asString());
        assertEquals("NOT_FOUND", json(r).path("code").asText());
    }

    private void assertInvalidParameter(Response r, String field) throws Exception {
        assertEquals(400, r.statusCode(), r.asString());
        JsonNode body = json(r);
        assertEquals("INVALID_PARAMETER", body.path("code").asText(), body.toString());
        assertEquals(field, body.path("fields").get(0).path("field").asText(), body.toString());
    }

    private static Set<UUID> ids(JsonNode items, String field) {
        return new HashSet<>(orderedIds(items, field));
    }

    private static List<UUID> orderedIds(JsonNode items, String field) {
        List<UUID> out = new ArrayList<>();
        items.forEach(i -> out.add(UUID.fromString(i.path(field).asText())));
        return out;
    }

    private static JsonNode byId(JsonNode items, String field, UUID id) {
        for (JsonNode i : items) if (id.toString().equals(i.path(field).asText())) return i;
        fail(field + "=" + id + " no está en " + items);
        return null;
    }

    private static List<String> actions(JsonNode timeline) {
        List<String> out = new ArrayList<>();
        timeline.forEach(s -> out.add(s.path("action").asText()));
        return out;
    }

    /** Fila de client_api_access de la correlación: status, interfaz, sujeto, rol, correo, cliente M2M y cantidad. */
    private Object[] assertAccess(String correlation, String interfaceId, int status, String code) {
        List<?> rows = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery("""
            select http_status, interface_id, user_subject, user_role, user_email, service_client_id, result_count, error_code
            from client_api_access where correlation_id=?1 order by id desc
            """).setParameter(1, correlation).getResultList());
        assertEquals(1, rows.size(), "una fila en client_api_access para " + correlation);
        Object[] row = (Object[]) rows.getFirst();
        assertEquals(status, ((Number) row[0]).intValue());
        assertEquals(interfaceId, row[1]);
        assertEquals(code, row[7]);
        return row;
    }

    // ---------- datos sembrados ----------
    /** Zona de la Instancia País con la que IF04 arma la agenda (Guayaquil si no hay snapshot). */
    private ZoneId countryZone() {
        List<?> rows = em.createNativeQuery("select timezone from core_instance_country_snapshot where instance_country_id=?1 limit 1")
            .setParameter(1, t).getResultList();
        String zone = rows.isEmpty() || rows.getFirst() == null ? null : rows.getFirst().toString();
        try { return zone == null || zone.isBlank() ? ZoneId.of("America/Guayaquil") : ZoneId.of(zone); }
        catch (RuntimeException e) { return ZoneId.of("America/Guayaquil"); }
    }

    /** Patrulla programada del Punto P1 con su ventana diaria a la hora local de {@code from}–{@code to}. */
    private void programmedPatrol(UUID protocol, String name, String code, Instant from, Instant to, ZoneId zone) {
        sql("""
            insert into patrol_definition(id,instance_country_id,point_id,protocol_id,code,name,structure_type,status,schedule_type,
              window_start,window_end,created_at,updated_at)
            values(?1,?2,?3,?4,?5,?6,'CLOSED','ACTIVO','PROGRAMMED',?7,?8,now(),now())
            """, UUID.randomUUID(), t, p1, protocol, code, name,
            LocalTime.ofInstant(from, zone), LocalTime.ofInstant(to, zone));
    }

    private void sql(String query, Object... args) {
        var q = em.createNativeQuery(query);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        q.executeUpdate();
    }

    private static String code(UUID id) {
        return "T" + id.toString().replace("-", "").substring(0, 19);
    }

    private static String hash() {
        return sha256(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private UUID zone(String name) {
        UUID id = UUID.randomUUID();
        sql("insert into territory_zone(id,instance_country_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?4,'ACTIVE',now(),now())",
            id, t, code(id), name);
        return id;
    }

    private UUID region(UUID zone) {
        UUID id = UUID.randomUUID();
        sql("insert into territory_region(id,instance_country_id,zone_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?4,?4,'ACTIVE',now(),now())",
            id, t, zone, code(id));
        return id;
    }

    private UUID company(UUID zone, UUID region, String name) {
        UUID id = UUID.randomUUID();
        sql("insert into company(id,instance_country_id,code,name,status,zone_id,region_id,created_at,updated_at) values(?1,?2,?3,?4,'ACTIVE',?5,?6,now(),now())",
            id, t, code(id), name, zone, region);
        sql("insert into company_region(id,instance_country_id,company_id,region_id,created_at,updated_at) values(?1,?2,?3,?4,now(),now())",
            UUID.randomUUID(), t, id, region);
        return id;
    }

    private UUID employee(UUID company, String name) {
        UUID employee = UUID.randomUUID();
        sql("""
            insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,
              required_change,updated_from_source_at,created_at,updated_at)
            values(?1,?2,?3,?4,?5,'Agente de seguridad','ACTIVE',false,now(),now(),now())
            """, UUID.randomUUID(), t, employee, company, name);
        return employee;
    }

    private void grant(long persona, String type, UUID scope) {
        sql("insert into user_operational_scope(id,instance_country_id,username,persona_id,scope_type,scope_id,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,now(),now())",
            UUID.randomUUID(), t, "ccc-" + UUID.randomUUID().toString().substring(0, 12), persona, type, scope);
    }

    private UUID point(UUID service, UUID company, String code, String status) {
        UUID id = UUID.randomUUID();
        sql("""
            insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,status,operational_assignment_status,created_at,updated_at)
            values(?1,?2,?3,?4,?5,'Lima','Lima','Cliente CCC',?6,?7,'ASSIGNED',now(),now())
            """, id, t, service, code, "Punto " + code, company, status);
        return id;
    }

    private UUID post(UUID point, String code, String name) {
        UUID id = UUID.randomUUID();
        sql("insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at) values(?1,?2,?3,?4,?5,'24/7',12,'II','TO_CONFIGURE',now(),now())",
            id, t, point, code, name);
        return id;
    }

    private UUID shift(UUID post, Instant starts, Instant ends, String name) {
        UUID id = UUID.randomUUID();
        sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,shift_name,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,now(),now())",
            id, t, post, starts, ends, name);
        return id;
    }

    /**
     * Supervisión de P1: Ana (Agente del puesto) figura como responsable del punto en el plan, y Marta está asignada al
     * turno vigente del Puesto de Supervisión SUP cuya Ruta incluye P1. El supervisor de IF02 debe ser Marta.
     */
    private void supervision(String s) {
        supervisor = employee(companyA, "Marta Ríos");
        sql("""
            insert into point_responsibility(id,instance_country_id,assignment_plan_id,point_id,starts_at,ends_at,employee_id,selected_at,
              selected_by,created_at,updated_at)
            values(?1,?2,?3,?4,?5,?6,?7,now(),'test',now(),now())
            """, UUID.randomUUID(), t, plan, p1, now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(11)), e1);
        UUID post = UUID.randomUUID(), route = UUID.randomUUID(), shift = UUID.randomUUID();
        sql("""
            insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,shift_start_time,
              day_mask,status,updated_by_username,created_at,updated_at)
            values(?1,?2,?3,?4,'Supervisor Norte','SUPERVISION','24/7','6-2','07:00',127,'ACTIVE','test',now(),now())
            """, post, t, companyA, "SUP-" + s);
        sql("""
            insert into supervision_route(id,instance_country_id,series_id,coordination_post_id,code,name,version_no,status,
              published_at,updated_by_username,created_at,updated_at)
            values(?1,?2,?1,?3,?4,'Ruta Norte',1,'ACTIVE',now(),'test',now(),now())
            """, route, t, post, "RUT-" + s);
        sql("""
            insert into supervision_route_point(id,instance_country_id,route_id,point_id,sort_order,point_code_snapshot,
              point_name_snapshot,created_at,updated_at)
            values(?1,?2,?3,?4,1,'P1','Punto P1',now(),now())
            """, UUID.randomUUID(), t, route, p1);
        sql("""
            insert into shift_occurrence(id,instance_country_id,coordination_post_id,supervision_route_id,starts_at,ends_at,
              shift_name,required,created_at,updated_at)
            values(?1,?2,?3,?4,?5,?6,'Día',true,now(),now())
            """, shift, t, post, route, now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(11)));
        assignment(shift, supervisor);
    }

    private UUID assignment(UUID shift, UUID employee) {
        UUID id = UUID.randomUUID();
        sql("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'PUBLISHED',now(),now())",
            id, t, plan, shift, employee);
        return id;
    }

    private void report(UUID id, UUID point, UUID post, UUID assignment, UUID employee, String status, Instant occurred, String title) {
        if (assignment != null)
            sql("""
                insert into operator_operational_report(id,instance_country_id,username,point_id,post_id,assignment_id,employee_id,report_type,
                  category,title,description,severity,status,occurred_at,created_at,updated_at)
                values(?1,?2,'agente.ccc',?3,?4,?5,?6,'INCIDENT','Seguridad',?7,'Descripción de prueba','HIGH',?8,?9,?10,?10)
                """, id, t, point, post, assignment, employee, title, status, occurred, occurred.plus(Duration.ofMinutes(1)));
        else
            sql("""
                insert into operator_operational_report(id,instance_country_id,username,point_id,post_id,report_type,category,title,description,
                  severity,status,source,occurred_at,created_at,updated_at)
                values(?1,?2,'comando.ccc',?3,?4,'INCIDENT','Seguridad',?5,'Descripción de prueba','MEDIUM',?6,'SGI_COMANDO',?7,?8,?8)
                """, id, t, point, post, title, status, occurred, occurred.plus(Duration.ofMinutes(1)));
    }

    /** Decisión de Consola (persona) o de STC (actor null: actor_username STC, actor_role SYSTEM). */
    private void decision(UUID report, String action, String previous, String resulting, Instant at, UUID actor) {
        if (actor != null)
            sql("""
                insert into operator_operational_report_decision(id,instance_country_id,report_id,action,previous_status,resulting_status,
                  actor_username,actor_role,actor_employee_id,created_at)
                values(?1,?2,?3,?4,?5,?6,'lsoto','SUPERVISOR',?7,?8)
                """, UUID.randomUUID(), t, report, action, previous, resulting, actor, at);
        else
            sql("""
                insert into operator_operational_report_decision(id,instance_country_id,report_id,action,previous_status,resulting_status,
                  actor_username,actor_role,created_at)
                values(?1,?2,?3,?4,?5,?6,'STC','SYSTEM',?7)
                """, UUID.randomUUID(), t, report, action, previous, resulting, at);
    }

    private UUID evidence(String targetType, UUID event, UUID target, Instant captured, String key) {
        UUID id = UUID.randomUUID();
        sql("""
            insert into evidence_object(id,instance_country_id,client_evidence_id,upload_batch_id,event_id,username,target_type,target_id,bucket,
              object_key,content_type,size_bytes,sha256,captured_at,source,status,received_at,assignment_id,employee_id)
            values(?1,?2,?3,?4,?5,'agente.ccc',?6,?7,?8,?9,'image/png',?10,?11,?12,'CAMERA','STORED',?12,?13,?14)
            """, id, t, UUID.randomUUID(), UUID.randomUUID(), event, targetType, target, storage.evidenceBucket(), key, (long) PNG.length,
            sha256(PNG), captured, a1, e1);
        return id;
    }

    /** Foto de Bitácora o Consigna registrada por el Operador (task_execution + task_execution_evidence). */
    private void taskEvidence(String targetType, UUID target, UUID group, Instant at, UUID evidence) {
        UUID execution = UUID.randomUUID();
        sql("""
            insert into task_execution(id,instance_country_id,execution_type,assignment_id,shift_occurrence_id,point_id,post_id,employee_id,username,
              target_type,target_id,group_id,protocol_version_no,executed_at,received_at,batch_id,correlation_id,device_id,payload_hash,payload_json,status)
            values(?1,?2,'TASK_EVIDENCE_SUBMITTED',?3,?4,?5,?6,?7,'agente.ccc',?8,?9,?10,1,?11,?11,?12,?13,'device-ccc',?14,'{}','RECEIVED')
            """, execution, t, a1, sh1, p1, po1, e1, targetType, target, group, at, UUID.randomUUID(), UUID.randomUUID(), hash());
        sql("insert into task_execution_evidence(task_execution_id,evidence_id,sort_order) values(?1,?2,1)", execution, evidence);
    }

    private UUID logbookProtocol(UUID post, String objectType, String code) {
        UUID id = UUID.randomUUID();
        sql("""
            insert into logbook_protocol(id,instance_country_id,post_id,code,name,object_type,application_type,status,updated_by_username,series_id,created_at,updated_at)
            values(?1,?2,?3,?4,?5,?6,'AMBOS','ACTIVO','test',?7,now(),now())
            """, id, t, post, code, "Protocolo " + code, objectType, UUID.randomUUID());
        return id;
    }

    private UUID accreditation(UUID protocol, String name) {
        UUID id = UUID.randomUUID();
        sql("insert into logbook_accreditation(id,instance_country_id,protocol_id,code,name,created_at,updated_at) values(?1,?2,?3,'STD',?4,now(),now())",
            id, t, protocol, name);
        return id;
    }

    private UUID field(UUID protocol, UUID accreditation, int order, String name, String type, String role, String options) {
        UUID id = UUID.randomUUID();
        if (role != null)
            sql("""
                insert into logbook_protocol_field(id,instance_country_id,protocol_id,accreditation_id,section,sort_order,name,field_type,capture_mode,
                  semantic_role,options_json,created_at,updated_at)
                values(?1,?2,?3,?4,'IDENTIFICACION',?5,?6,?7,'MANUAL',?8,?9,now(),now())
                """, id, t, protocol, accreditation, order, name, type, role, options);
        else
            sql("""
                insert into logbook_protocol_field(id,instance_country_id,protocol_id,accreditation_id,section,sort_order,name,field_type,capture_mode,
                  options_json,created_at,updated_at)
                values(?1,?2,?3,?4,'IDENTIFICACION',?5,?6,?7,'MANUAL',?8,now(),now())
                """, id, t, protocol, accreditation, order, name, type, options);
        return id;
    }

    /** field_values_json en el orden de captura: id del campo → valor. */
    private String values(Object... pairs) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i].toString(), pairs[i + 1].toString());
        try {
            return mapper.writeValueAsString(out);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private UUID logbookRecord(UUID protocol, UUID accreditation, String status, Instant captured, String values) {
        UUID id = UUID.randomUUID();
        sql("""
            insert into operator_logbook_record(id,instance_country_id,assignment_id,point_id,post_id,employee_id,username,protocol_id,protocol_version,
              accreditation_id,captured_at,payload_hash,correlation_id,status,field_values_json)
            values(?1,?2,?3,?4,?5,?6,'agente.ccc',?7,1,?8,?9,?10,?11,?12,?13)
            """, id, t, a1, p1, po1, e1, protocol, accreditation, captured, hash(), UUID.randomUUID(), status, values);
        return id;
    }

    private UUID camera(UUID point, String code, String ip, String user) {
        UUID id = UUID.randomUUID();
        sql("""
            insert into secelec_component(id,instance_country_id,point_id,family,component_type,code,name,status,updated_by,ip,port,channel,username,
              password_cipher,camera_brand,streaming_enabled,latitude,longitude,location,created_at,updated_at)
            values(?1,?2,?3,'VIDEO','Cámara domo',?4,?5,'ACTIVE','test',?6,554,1,?7,?8,'HIKVISION',true,-12.0465,-77.0429,'Garita principal',now(),now())
            """, id, t, point, code, "Cámara " + code, ip, user, cipher.encrypt(cameraSecret));
        return id;
    }

    private UUID atsPackage(UUID point, int revision, boolean current) {
        UUID id = UUID.randomUUID();
        sql("""
            insert into ats_point_package(id,instance_country_id,point_id,revision_no,original_filename,archive_sha256,plan_internal_path,
              plan_content_type,ats_file,plan_image,imported_by_username,is_current,plan_sha256,plan_width_px,plan_height_px,plan_level_code,
              plan_level_name,published_at,created_at,updated_at)
            values(?1,?2,?3,?4,'punto.ats',?5,'plan/plano.png','image/png',?6,?7,'test',?8,?9,1,1,'N1','Nivel 1',?10,now(),now())
            """, id, t, point, revision, hash(), new byte[] {1, 2, 3}, PNG, current, sha256(PNG), now.minus(Duration.ofDays(3 - revision)));
        return id;
    }
}
