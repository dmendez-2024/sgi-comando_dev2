package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Detalle del registro: cada foto del Agente llega con las fotos de referencia que le corresponden (referenceIds). */
@QuarkusTest
class EvidenceReferencesDatabaseTest {
    @Inject EntityManager em;
    final UUID tenant = UUID.randomUUID(), point = UUID.randomUUID(), post = UUID.randomUUID(), event = UUID.randomUUID();

    void sql(String sql, Object... args) {
        var q = em.createNativeQuery(sql);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        q.executeUpdate();
    }

    /** Tablas temporales que tapan a las reales: la prueba no escribe en la base compartida. */
    void isolated(Runnable test) {
        QuarkusTransaction.begin();
        try {
            em.unwrap(org.hibernate.Session.class).doWork(c -> c.unwrap(org.postgresql.PGConnection.class).setPrepareThreshold(0));
            for (String table : List.of("point", "post", "relief_event", "operator_relief_evidence", "operator_relief_submission", "operator_logbook_record",
                "logbook_protocol_field", "evidence_object", "inventory_report_item_evidence", "task_execution", "task_execution_evidence", "visual_review",
                "visual_review_standard", "standard_reference_image", "consignment_compliance", "consignment_evidence", "operational_assignment", "shift_occurrence",
                "patrol_execution", "patrol_plan", "patrol_checkpoint", "patrol_checkpoint_execution"))
                sql("create temp table " + table + " on commit drop as select * from public." + table + " with no data");
            sql("insert into point(id,instance_country_id,company_id) values (?1,?2,?3)", point, tenant, UUID.randomUUID());
            sql("insert into post(id,instance_country_id,point_id) values (?1,?2,?3)", post, tenant, point);
            test.run();
        } finally {
            QuarkusTransaction.rollback();
        }
    }

    ArrayNode photos() { return photos(event); }

    ArrayNode photos(UUID event) {
        var resource = new OperationalEvidenceResource();
        resource.em = em;
        resource.mapper = new ObjectMapper();
        resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
        resource.scope = new OperationalScopeService() { @Override public void requireCompanyForCompanyRoles(UUID companyId) { } };
        ArrayNode listed = resource.list(event);
        List<String> served = new ArrayList<>();
        resource.referenceList(event).forEach(ref -> served.add(ref.path("id").asText()));
        listed.forEach(photo -> photo.path("referenceIds").forEach(id -> assertEquals(true, served.contains(id.asText()), "solo referencias que el detalle puede abrir")));
        return listed;
    }

    static List<String> references(ArrayNode photos, String field, String value) {
        for (JsonNode photo : photos) if (value.equals(photo.path(field).asText())) {
            List<String> ids = new ArrayList<>();
            photo.path("referenceIds").forEach(id -> ids.add(id.asText()));
            return ids;
        }
        throw new AssertionError("Falta la foto " + value + " en " + photos);
    }

    void relief(String context) {
        sql("insert into relief_event(id,instance_country_id,post_id) values (?1,?2,?3)", event, tenant, post);
        sql("insert into operator_relief_submission(id,instance_country_id,context_json) values (?1,?2,cast(?3 as text))", event, tenant, context);
    }

    UUID reliefPhoto(String purpose) {
        UUID id = UUID.randomUUID();
        sql("insert into operator_relief_evidence(id,instance_country_id,event_id,purpose,content_type,created_at) values (?1,?2,?3,?4,'image/jpeg',now())", id, tenant, event, purpose);
        return id;
    }

    UUID standard(String targetType, UUID target, int position, String title) {
        UUID id = UUID.randomUUID();
        sql("insert into standard_reference_image(id,instance_country_id,target_type,target_id,position,title,size_bytes) values (?1,?2,?3,?4,?5,?6,1)", id, tenant, targetType, target, position, title);
        return id;
    }

    /** Copia de la foto en evidence_object con su ejecución; devuelve la ejecución. */
    UUID execution(UUID evidence, UUID clientEvidence, UUID target, String type) {
        UUID task = UUID.randomUUID();
        sql("insert into evidence_object(id,instance_country_id,client_evidence_id,event_id,target_id,content_type,status) values (?1,?2,?3,?4,?5,'image/jpeg','ATTACHED')", evidence, tenant, clientEvidence, event, target);
        sql("insert into task_execution(id,instance_country_id,execution_type,point_id,group_id) values (?1,?2,?3,?4,?5)", task, tenant, type, point, event);
        sql("insert into task_execution_evidence(task_execution_id,evidence_id,sort_order) values (?1,?2,1)", task, evidence);
        return task;
    }

    UUID review(UUID task, String type, String status, String at) {
        UUID id = UUID.randomUUID();
        sql("insert into visual_review(id,instance_country_id,task_execution_id,validation_type,status,match_score,match_threshold,created_at) values (?1,?2,?3,?4,?5,0.21,0.42,cast(?6 as timestamptz))", id, tenant, task, type, status, at);
        return id;
    }

    void station(UUID task, int index) {
        sql("update task_execution set payload_json=?1 where id=?2", "{\"purpose\":\"station_" + index + "\"}", task);
    }

    void sent(UUID review, UUID image, int position) {
        sql("insert into visual_review_standard(id,review_id,standard_image_id,position) values (?1,?2,?3,?4)", UUID.randomUUID(), review, image, position);
    }

    @Test
    void enElRelevoCadaFotoLlevaLoQueSeEnvioAVisint() {
        isolated(() -> {
            relief("{\"stationPhotos\":[\"Entrada\",\"Garita\"]}");
            UUID face = reliefPhoto("entrant_face"), first = reliefPhoto("station_0"), second = reliefPhoto("station_1"), employee = UUID.randomUUID();
            reliefPhoto("entrant_full");
            UUID oldImage = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
            UUID faceReview = review(execution(UUID.randomUUID(), face, post, "RELIEF_FACE_CAPTURED"), "FACE", "PASSED", "2026-12-23T07:00Z");
            sql("update visual_review set reference_employee_id=?1 where id=?2", employee, faceReview);
            UUID firstTask = execution(UUID.randomUUID(), first, post, "RELIEF_STATION_CAPTURED");
            sent(review(firstTask, "SITE", "PASSED", "2026-12-23T07:00Z"), oldImage, 1);
            UUID secondTask = execution(UUID.randomUUID(), second, post, "RELIEF_STATION_CAPTURED");
            station(firstTask, 0);
            station(secondTask, 1);
            // Como al encolar la revisión: con cada foto del puesto van todas las fotos estándar del Puesto.
            for (UUID review : List.of(review(firstTask, "SITE", "FAILED", "2026-12-23T08:00Z"), review(secondTask, "SITE", "PASSED", "2026-12-23T07:00Z"))) {
                sent(review, a, 1);
                sent(review, b, 2);
            }

            ArrayNode photos = photos();
            assertEquals(List.of(employee.toString()), references(photos, "purpose", "entrant_face"), "el rostro, con la foto del empleado");
            assertEquals(List.of(a.toString()), references(photos, "purpose", "station_0"), "la de su lugar, de su última revisión");
            assertEquals(List.of(b.toString()), references(photos, "purpose", "station_1"), "la de su lugar, no la primera del Puesto");
            assertEquals(List.of(), references(photos, "purpose", "entrant_full"), "el cuerpo completo no se compara con una foto");
            for (JsonNode photo : photos) if (photo.path("purpose").asText().equals("station_0")) {
                assertEquals("FAILED", photo.path("visintStatus").asText());
                assertEquals("Entrada", photo.path("label").asText());
            }
        });
    }

    @Test
    void elCasoVisintDeUnaFotoDelPuestoLlevaSuNombreYSuReferencia() {
        isolated(() -> {
            sql("insert into operator_relief_submission(id,instance_country_id,context_json) values (?1,?2,cast(?3 as text))", event, tenant, "{\"stationPhotos\":[\"Entrada\",\"Garita\"]}");
            UUID evidence = UUID.randomUUID(), image = UUID.randomUUID();
            UUID task = execution(evidence, UUID.randomUUID(), post, "RELIEF_STATION_CAPTURED");
            station(task, 1);
            UUID review = review(task, "SITE", "FAILED", "2026-12-23T07:00Z");
            sent(review, UUID.randomUUID(), 1);
            sent(review, image, 2);
            // El detalle del caso se abre con la ejecución de esa foto, no con el relevo.
            ArrayNode photos = photos(task);
            assertEquals(1, photos.size());
            assertEquals("Garita", photos.get(0).path("label").asText());
            assertEquals(List.of(image.toString()), references(photos, "id", evidence.toString()));
        });
    }

    @Test
    void sinRevisionSeEmparejaSoloSiElPuestoConservaElNombreQueVioElAgente() {
        isolated(() -> {
            relief("{\"stationPhotos\":[\"Entrada\",\"Acceso viejo\"]}");
            reliefPhoto("station_0");
            reliefPhoto("station_1");
            UUID entrance = standard("POST_CONFIG", post, 1, "Entrada");
            standard("POST_CONFIG", post, 2, "Acceso nuevo");
            ArrayNode photos = photos();
            assertEquals(List.of(entrance.toString()), references(photos, "purpose", "station_0"));
            assertEquals(List.of(), references(photos, "purpose", "station_1"), "el puesto cambió esa foto después del relevo");
            assertFalse(photos.get(0).has("visintStatus"));
        });
    }

    @Test
    void siSoloSeRevisoElRostroLasFotosDelPuestoConservanSuReferencia() {
        isolated(() -> {
            relief("{\"stationPhotos\":[\"Entrada\",\"Garita\"]}");
            UUID face = reliefPhoto("entrant_face"), employee = UUID.randomUUID();
            reliefPhoto("station_0");
            reliefPhoto("station_1");
            sql("update visual_review set reference_employee_id=?1 where id=?2", employee,
                review(execution(UUID.randomUUID(), face, post, "RELIEF_FACE_CAPTURED"), "FACE", "PASSED", "2026-12-23T07:00Z"));
            UUID entrance = standard("POST_CONFIG", post, 1, "Entrada"), booth = standard("POST_CONFIG", post, 2, "Garita");
            ArrayNode photos = photos();
            assertEquals(List.of(employee.toString()), references(photos, "purpose", "entrant_face"));
            assertEquals(List.of(entrance.toString()), references(photos, "purpose", "station_0"));
            assertEquals(List.of(booth.toString()), references(photos, "purpose", "station_1"));
        });
    }

    @Test
    void enBitacoraCadaCampoLlevaSuReferenciaAunqueSoloSeRevisaraUno() {
        isolated(() -> {
            UUID protocol = UUID.randomUUID(), accreditation = UUID.randomUUID(), credential = UUID.randomUUID(), plate = UUID.randomUUID(), passport = UUID.randomUUID(), seal = UUID.randomUUID();
            sql("insert into operator_logbook_record(id,instance_country_id,point_id,protocol_id,accreditation_id,evidence_refs_json,exit_evidence_refs_json) values (?1,?2,?3,?4,?5,cast(?6 as text),cast(?7 as text))",
                event, tenant, point, protocol, accreditation, "[\"" + credential + "\",\"" + plate + "\"]", "[\"" + seal + "\"]");
            int order = 1;
            for (UUID field : List.of(credential, plate, passport, seal))
                sql("insert into logbook_protocol_field(id,instance_country_id,name,section,sort_order,protocol_id,accreditation_id,evidence_required,field_type) values (?1,?2,?3,'A',?4,?5,?6,?7,'IMAGEN')",
                    field, tenant, field.equals(credential) ? "Credencial" : field.equals(plate) ? "Placa" : field.equals(passport) ? "Pasaporte" : "Sello", order++, protocol, accreditation, field.equals(passport));
            UUID model = UUID.randomUUID(), review = review(execution(UUID.randomUUID(), UUID.randomUUID(), credential, "TASK_EVIDENCE_SUBMITTED"), "SITE", "PASSED", "2026-12-23T07:00Z");
            sent(review, model, 1);
            sql("update visual_review set standard_target_type='LOGBOOK_FIELD',standard_target_id=?1 where id=?2", credential, review);
            standard("LOGBOOK_FIELD", credential, 1, null);
            UUID plateModel = standard("LOGBOOK_FIELD", plate, 1, null), passportModel = standard("LOGBOOK_FIELD", passport, 1, null), sealModel = standard("LOGBOOK_FIELD", seal, 1, null);
            ArrayNode photos = photos();
            assertEquals(List.of(model.toString()), references(photos, "label", "Ingreso · Credencial"), "la que se envió a VISINT, no la vigente");
            assertEquals(List.of(plateModel.toString()), references(photos, "label", "Ingreso · Placa"));
            assertEquals(List.of(passportModel.toString()), references(photos, "source", "NOT_CAPTURED"));
            assertEquals(List.of(sealModel.toString()), references(photos, "label", "Salida · Sello"));
        });
    }

    @Test
    void enBitacoraLaFotoQueNoLlegoTambienLlevaLaReferenciaDeSuCampo() {
        isolated(() -> {
            UUID credential = UUID.randomUUID(), plate = UUID.randomUUID();
            sql("insert into operator_logbook_record(id,instance_country_id,point_id,evidence_refs_json) values (?1,?2,?3,cast(?4 as text))", event, tenant, point, "[\"" + credential + "\",\"" + plate + "\"]");
            sql("insert into logbook_protocol_field(id,instance_country_id,name,section,sort_order) values (?1,?2,'Credencial','A',1)", credential, tenant);
            sql("insert into logbook_protocol_field(id,instance_country_id,name,section,sort_order) values (?1,?2,'Placa','A',2)", plate, tenant);
            execution(UUID.randomUUID(), UUID.randomUUID(), credential, "LOGBOOK_ENTRY");
            UUID model = standard("LOGBOOK_FIELD", credential, 1, null), front = standard("LOGBOOK_FIELD", plate, 1, null), back = standard("LOGBOOK_FIELD", plate, 2, null);
            ArrayNode photos = photos();
            assertEquals(List.of(model.toString()), references(photos, "label", "Credencial"));
            assertEquals(List.of(front.toString(), back.toString()), references(photos, "source", "MISSING"));
        });
    }

    /** Foto de un hito recibida en Comando; devuelve su id. */
    UUID patrolPhoto(UUID assignment, UUID checkpoint, String status, String capturedAt) {
        UUID id = UUID.randomUUID();
        sql("insert into evidence_object(id,instance_country_id,client_evidence_id,event_id,assignment_id,target_type,target_id,content_type,status,captured_at) values (?1,?2,?3,?4,?5,'PATROL_CHECKPOINT',?6,'image/jpeg',?7,cast(?8 as timestamptz))",
            id, tenant, UUID.randomUUID(), UUID.randomUUID(), assignment, checkpoint, status, capturedAt);
        return id;
    }

    @Test
    void enLaPatrullaDistingueLaFotoQueNoLlegoDeLaRecibidaSinUnir() {
        isolated(() -> {
            UUID assignment = UUID.randomUUID(), plan = UUID.randomUUID(), definition = UUID.randomUUID();
            sql("insert into patrol_plan(id,instance_country_id,post_id,patrol_definition_id) values (?1,?2,?3,?4)", plan, tenant, post, definition);
            sql("insert into patrol_execution(id,instance_country_id,patrol_plan_id,assignment_id,started_at,finished_at) values (?1,?2,?3,?4,cast('2026-12-20T15:13Z' as timestamptz),cast('2026-12-20T15:20Z' as timestamptz))", event, tenant, plan, assignment);
            List<String> names = List.of("Unida", "Recibida", "Ausente", "Otra ronda", "Otro turno", "Unida a otra", "Ya adjunta", "Sin foto");
            List<UUID> checkpoints = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                UUID checkpoint = UUID.randomUUID();
                checkpoints.add(checkpoint);
                sql("insert into patrol_checkpoint(id,instance_country_id,patrol_definition_id,sequence_no,name) values (?1,?2,?3,?4,?5)", checkpoint, tenant, definition, i + 1, names.get(i));
                sql("insert into patrol_checkpoint_execution(id,instance_country_id,patrol_execution_id,checkpoint_id,result,validated_at,evidence_json) values (?1,?2,?3,?4,'CUMPLIDO',cast(?5 as timestamptz),cast(?6 as text))",
                    UUID.randomUUID(), tenant, event, checkpoint, "2026-12-20T15:14:0" + i + "Z", "{\"captured\":" + !names.get(i).equals("Sin foto") + "}");
            }
            UUID linked = patrolPhoto(assignment, checkpoints.get(0), "ATTACHED", "2026-12-20T15:14Z"), foreign = patrolPhoto(assignment, checkpoints.get(5), "STORED", "2026-12-20T15:14Z");
            // Un segundo intento de un hito que ya tiene su foto no es una foto que falte.
            patrolPhoto(assignment, checkpoints.get(0), "STORED", "2026-12-20T15:15Z");
            patrolPhoto(assignment, checkpoints.get(1), "STORED", "2026-12-20T15:14Z");
            patrolPhoto(assignment, checkpoints.get(3), "STORED", "2026-12-20T15:12Z");
            patrolPhoto(assignment, checkpoints.get(3), "STORED", "2026-12-20T15:21Z");
            patrolPhoto(UUID.randomUUID(), checkpoints.get(4), "STORED", "2026-12-20T15:14Z");
            patrolPhoto(assignment, checkpoints.get(6), "ATTACHED", "2026-12-20T15:14Z");
            for (UUID photo : List.of(linked, foreign)) {
                UUID task = UUID.randomUUID();
                sql("insert into task_execution(id,instance_country_id,execution_type,point_id,patrol_execution_id) values (?1,?2,'PATROL_CHECKPOINT_COMPLETED',?3,?4)", task, tenant, point, photo.equals(linked) ? event : UUID.randomUUID());
                sql("insert into task_execution_evidence(task_execution_id,evidence_id,sort_order) values (?1,?2,1)", task, photo);
            }

            List<String> shown = new ArrayList<>();
            photos().forEach(photo -> shown.add(photo.path("label").asText() + "=" + photo.path("source").asText() + (photo.path("stored").asBoolean() ? "+stored" : "")));
            assertEquals(List.of("Hito 1 · Unida=OBJECT", "Hito 2 · Recibida=MISSING+stored", "Hito 3 · Ausente=MISSING", "Hito 4 · Otra ronda=MISSING",
                "Hito 5 · Otro turno=MISSING", "Hito 6 · Unida a otra=MISSING", "Hito 7 · Ya adjunta=MISSING"), shown);
        });
    }

    @Test
    void laConsignaCumplidaMuestraLasFotosDeSusEvidenciasConSuReferencia() {
        isolated(() -> {
            UUID consignment = UUID.randomUUID(), assignment = UUID.randomUUID(), shift = UUID.randomUUID(), door = UUID.randomUUID(), keys = UUID.randomUUID(), empty = UUID.randomUUID(), other = UUID.randomUUID();
            sql("insert into shift_occurrence(id,instance_country_id,post_id) values (?1,?2,?3)", shift, tenant, post);
            sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id) values (?1,?2,?3)", assignment, tenant, shift);
            sql("insert into consignment_compliance(id,instance_country_id,assignment_id,consignment_id,result,photo_count) values (?1,?2,?3,?4,'CUMPLIDA',2)", event, tenant, assignment, consignment);
            int order = 1;
            for (UUID evidence : List.of(door, keys, empty, other))
                sql("insert into consignment_evidence(id,instance_country_id,consignment_id,sort_order,name) values (?1,?2,?3,?4,?5)", evidence, tenant,
                    evidence.equals(other) ? UUID.randomUUID() : consignment, order++, evidence.equals(door) ? "Puerta" : evidence.equals(keys) ? "Llaves" : "Otra");
            UUID keysPhoto = UUID.randomUUID(), doorPhoto = UUID.randomUUID(), foreignPhoto = UUID.randomUUID(), doorTask = null;
            for (UUID photo : List.of(keysPhoto, doorPhoto, foreignPhoto)) {
                UUID target = photo.equals(keysPhoto) ? keys : photo.equals(doorPhoto) ? door : other;
                UUID task = execution(photo, UUID.randomUUID(), target, "TASK_EVIDENCE_SUBMITTED");
                // El Agente las envía con la asignación, no con el cumplimiento.
                sql("update task_execution set target_type='CONSIGNMENT_EVIDENCE',target_id=?1,group_id=?2 where id=?3", target, assignment, task);
                if (photo.equals(doorPhoto)) doorTask = task;
            }
            UUID sentImage = UUID.randomUUID(), doorReview = review(doorTask, "SITE", "FAILED", "2026-12-23T07:00Z");
            sent(doorReview, sentImage, 1);
            sql("update visual_review set standard_target_type='CONSIGNMENT_EVIDENCE',standard_target_id=?1 where id=?2", door, doorReview);
            standard("CONSIGNMENT_EVIDENCE", door, 1, null);
            UUID keysModel = standard("CONSIGNMENT_EVIDENCE", keys, 1, null);
            standard("CONSIGNMENT_EVIDENCE", empty, 1, null);

            ArrayNode photos = photos();
            assertEquals(List.of("Puerta", "Llaves"), List.of(photos.get(0).path("label").asText(), photos.get(1).path("label").asText()));
            assertEquals(2, photos.size(), "ni la foto de otra consigna del mismo turno ni la evidencia que no se tomó");
            assertEquals("FAILED", photos.get(0).path("visintStatus").asText());
            assertEquals(List.of(sentImage.toString()), references(photos, "label", "Puerta"), "la que se envió a VISINT, no la vigente");
            assertEquals(List.of(keysModel.toString()), references(photos, "label", "Llaves"));
            // El caso VISINT de esa foto, en la Consola, lleva el mismo nombre.
            assertEquals("Puerta", photos(doorTask).get(0).path("label").asText());
        });
    }
}
