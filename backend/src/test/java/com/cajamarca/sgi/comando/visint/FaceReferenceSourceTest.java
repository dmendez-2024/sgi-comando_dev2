package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter;
import com.cajamarca.sgi.comando.storage.Digests;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** Referencia FACE: la foto del empleado en DHO, sin guardarla. */
class FaceReferenceSourceTest {
    static final UUID EMPLOYEE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    static FaceReferenceSource source(DhoEmployeePhotoAdapter dho) {
        FaceReferenceSource s = new FaceReferenceSource();
        s.dho = dho;
        return s;
    }

    @Test void dhoPhotoBecomesTheInlineReferenceOfTheEmployee() {
        AtomicLong asked = new AtomicLong();
        var ref = source(new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { asked.set(personaId); return new EmployeePhoto(PNG, "image/png"); }
        }).reference(12345L, EMPLOYEE);
        assertEquals(12345L, asked.get(), "se consulta DHO por personaId");
        assertEquals(EMPLOYEE, ref.referenceId(), "referenceId = employeeId");
        assertEquals("image/png", ref.contentType());
        assertArrayEquals(PNG, ref.content());
        assertEquals(Digests.sha256Hex(PNG), ref.sha256());
    }

    @Test void withoutPersonaThereIsNothingToCompare() {
        DhoEmployeePhotoAdapter never = new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { throw new AssertionError("no debe consultar DHO"); }
        };
        assertThrows(FaceReferenceSource.MissingReferenceException.class, () -> source(never).reference((Long) null, EMPLOYEE));
        assertThrows(FaceReferenceSource.MissingReferenceException.class, () -> source(never).reference(0L, EMPLOYEE));
    }

    @Test void dhoWithoutPhotoIsFinal() {
        var e = assertThrows(FaceReferenceSource.MissingReferenceException.class, () -> source(new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { return null; }
        }).reference(12345L, EMPLOYEE));
        assertTrue(e.getMessage().contains("DHO"));
    }

    @Test void dhoFailureIsRetriedLikeAVisintOutage() {
        var e = assertThrows(VisintUnavailableException.class, () -> source(new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { throw new InterconnectionException("DHO_EMPLOYEE_PHOTO_HTTP_503", "DHO caído"); }
        }).reference(12345L, EMPLOYEE));
        assertTrue(e.getMessage().contains("DHO_EMPLOYEE_PHOTO_HTTP_503"), e.getMessage());
    }

    /** Una falla no prevista de DHO (CORE, red…) también es temporal: no debe salir como error inesperado del worker. */
    @Test void unexpectedDhoFailureIsAlsoRetried() {
        var e = assertThrows(VisintUnavailableException.class, () -> source(new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { throw new IllegalStateException("CORE sin binding"); }
        }).reference(12345L, EMPLOYEE));
        assertTrue(e.getMessage().contains("CORE sin binding"), e.getMessage());
    }
}
