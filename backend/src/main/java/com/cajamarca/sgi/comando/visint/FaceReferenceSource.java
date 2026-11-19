package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter;
import com.cajamarca.sgi.comando.storage.Digests;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.UUID;

/**
 * Referencia de las revisiones FACE: la foto del empleado en DHO (la misma que muestra Asignaciones), consultada al
 * enviar la revisión y sin guardarla en SGI Comando.
 */
@ApplicationScoped
public class FaceReferenceSource {
    @Inject DhoEmployeePhotoAdapter dho;

    /** El empleado no tiene foto que comparar (sin persona en DHO o DHO no tiene foto): no se reintenta. */
    public static class MissingReferenceException extends RuntimeException {
        public MissingReferenceException(String message) { super(message); }
    }

    /** Foto de DHO del empleado del país. MissingReferenceException si no hay; VisintUnavailableException si DHO falla (se reintenta). */
    public VisintPort.InlineRef reference(UUID tenant, UUID employeeId) {
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        if (e == null) throw new MissingReferenceException("El empleado no existe en SGI Comando");
        return reference(e.personaId, employeeId);
    }

    /** Igual que {@link #reference(UUID, UUID)} con la persona ya resuelta. referenceId = employeeId. */
    public VisintPort.InlineRef reference(Long personaId, UUID employeeId) {
        if (personaId == null || personaId <= 0) throw new MissingReferenceException("El empleado no tiene una persona asociada en DHO");
        DhoEmployeePhotoAdapter.EmployeePhoto photo;
        try {
            photo = dho.fetch(personaId);
        } catch (InterconnectionException error) {
            throw new VisintUnavailableException("No se pudo obtener la foto del empleado en DHO (" + error.code() + ")", error);
        } catch (RuntimeException error) {
            // Cualquier otra falla al consultar DHO (CORE, red, respuesta inesperada) es temporal: se reintenta.
            throw new VisintUnavailableException("No se pudo obtener la foto del empleado en DHO: " + error.getMessage(), error);
        }
        if (photo == null) throw new MissingReferenceException("DHO no tiene una fotografía del empleado");
        return new VisintPort.InlineRef(employeeId, photo.contentType(), photo.bytes(), Digests.sha256Hex(photo.bytes()));
    }
}
