package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Un número por asignación, sin repetirlo entre turnos del mismo puesto y día operativo. */
@ApplicationScoped
public class DuressNumbers {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject CountryZone countryZone;
    private final SecureRandom random = new SecureRandom();

    public Integer forAssignment(UUID assignmentId) {
        List<?> rows = em.createNativeQuery("select number_value from operator_duress_number where instance_country_id=:tenant and assignment_id=:assignment")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("assignment", assignmentId).setMaxResults(1).getResultList();
        return rows.isEmpty() ? null : ((Number) rows.get(0)).intValue();
    }

    /** Se llama dentro de la transacción que confirma el relevo. El bloqueo del puesto serializa sus turnos. */
    public Integer createAfterRelief(UUID postId, UUID assignmentId, Instant shiftStartsAt) {
        em.createNativeQuery("select id from post where id=:post and instance_country_id=:tenant for update")
            .setParameter("post", postId).setParameter("tenant", tenant.instanceCountryId()).getSingleResult();
        Integer existing = forAssignment(assignmentId);
        if (existing != null) return existing;
        LocalDate day = shiftStartsAt.atZone(countryZone.zone()).toLocalDate();
        Set<Integer> used = new HashSet<>();
        for (Object value : em.createNativeQuery("select number_value from operator_duress_number where instance_country_id=:tenant and post_id=:post and operating_date=:day")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("post", postId).setParameter("day", day).getResultList())
            used.add(((Number) value).intValue());
        Integer number = choose(used, random);
        if (number == null) return null; // Más de 20 turnos: no bloquea el relevo ni repite un número.
        em.createNativeQuery("insert into operator_duress_number(id,instance_country_id,post_id,assignment_id,operating_date,number_value) values(:id,:tenant,:post,:assignment,:day,:number)")
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("post", postId).setParameter("assignment", assignmentId)
            .setParameter("day", day).setParameter("number", number).executeUpdate();
        return number;
    }

    static Integer choose(Set<Integer> used, SecureRandom random) {
        List<Integer> available = new ArrayList<>(20);
        for (int value = 1; value <= 20; value++) if (!used.contains(value)) available.add(value);
        return available.isEmpty() ? null : available.get(random.nextInt(available.size()));
    }
}
