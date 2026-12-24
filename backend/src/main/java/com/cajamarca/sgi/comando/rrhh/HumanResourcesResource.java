package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.smc.SkillProfiles;
import com.cajamarca.sgi.comando.smc.SkillProfiles.EmployeeSkills;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Path("/api/human-resources")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class HumanResourcesResource {
    static final double REFERENCE_HOURS = 44;
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject AssignmentScopeService scope;
    @Inject EntityManager em;
    @Inject SkillProfiles skillProfiles;
    @Inject UtilizationCutStore cuts;

    public record Option(String value, String label) {}
    public record Skill(String code, String label, BigDecimal level) {}
    public record Unavailability(String type, Instant startsAt, Instant endsAt, String reason) {}
    public record Person(UUID id, String name, String identificationNumber, String role, UUID companyId,
        String company, String corporateEmail, String mobilePhone, BigDecimal idScore, double assignedHours,
        int scheduledShifts, boolean available, List<String> cities, List<Skill> skills,
        List<Unavailability> unavailability, boolean transferPending, LocalDate birthDate, LocalDate employmentStartDate,
        Long ageYears, Long serviceDays, Long serviceMonths, Long serviceYears, Utilization utilization, String genero,
        String availability, String availabilityReason, SkillProfiles.Source skillsSource) {
        public Person(UUID id,String name,String identificationNumber,String role,UUID companyId,String company,String corporateEmail,String mobilePhone,BigDecimal idScore,double assignedHours,int scheduledShifts,boolean available,List<String> cities,List<Skill> skills,List<Unavailability> unavailability,boolean transferPending,LocalDate birthDate,LocalDate employmentStartDate,Long ageYears,Long serviceDays,Long serviceMonths,Long serviceYears,Utilization utilization,String genero,String availability,String availabilityReason) {
            this(id,name,identificationNumber,role,companyId,company,corporateEmail,mobilePhone,idScore,assignedHours,scheduledShifts,available,cities,skills,unavailability,transferPending,birthDate,employmentStartDate,ageYears,serviceDays,serviceMonths,serviceYears,utilization,genero,availability,availabilityReason,null);
        }
        /** Sin estado explícito (compatibilidad): disponible o sin disponibilidad según el booleano, sin motivo. */
        public Person(UUID id, String name, String identificationNumber, String role, UUID companyId,
            String company, String corporateEmail, String mobilePhone, BigDecimal idScore, double assignedHours,
            int scheduledShifts, boolean available, List<String> cities, List<Skill> skills,
            List<Unavailability> unavailability, boolean transferPending, LocalDate birthDate, LocalDate employmentStartDate,
            Long ageYears, Long serviceDays, Long serviceMonths, Long serviceYears, Utilization utilization, String genero) {
            this(id, name, identificationNumber, role, companyId, company, corporateEmail, mobilePhone, idScore, assignedHours,
                scheduledShifts, available, cities, skills, unavailability, transferPending, birthDate, employmentStartDate,
                ageYears, serviceDays, serviceMonths, serviceYears, utilization, genero, available ? AVAILABLE : UNAVAILABLE, null);
        }
    }
    /** Estados de disponibilidad de hoy a 56 días. Solo AVAILABLE equivale a available = true. */
    public static final String AVAILABLE = "AVAILABLE", TO_VERIFY = "TO_VERIFY", UNAVAILABLE = "UNAVAILABLE";
    public record Availability(String state, String reason) {
        boolean available() { return AVAILABLE.equals(state); }
    }
    /**
     * Disponibilidad de hoy a 56 días (Gerencia, 18/12/2026): se evalúa sobre el mismo período del motor que la utilización,
     * no por semana (en un 14-7 una semana libre no dice nada). Regla de la reunión:
     * <ul>
     *   <li>Sin disponibilidad: transferencia pendiente, vacaciones, permiso o descanso médico en la semana consultada
     *       (solo en su período, Gerencia 21/12: sus horas ya se descuentan de la capacidad de 56 días en el motor),
     *       capacidad conocida 0, o utilización mayor al 95 %.</li>
     *   <li>Por verificar: información insuficiente para decidir (semanas sin publicar, capacidad desconocida, agente sin
     *       turnos, turnos con conflictos o sin corte todavía).</li>
     *   <li>Disponible: utilización de 56 días igual o menor a 95 % ({@link #AVAILABLE_UP_TO}) y sin restricciones.</li>
     * </ul>
     */
    static Availability availability(Utilization u, boolean absences, boolean transfer) {
        if (transfer) return new Availability(UNAVAILABLE, "Transferencia pendiente");
        if (absences) return new Availability(UNAVAILABLE, "Vacaciones, permiso o descanso médico en la semana consultada");
        ShiftUtilization.Period p56 = u.p56();
        if (p56 == null) return new Availability(TO_VERIFY, "Sin cálculo de los próximos 56 días");
        if (p56.status() == ShiftUtilization.Status.REVISAR_CONFLICTO)
            return new Availability(TO_VERIFY, conflictReason(u.conflicts()));
        Double cap = p56.capacity();
        if (cap == null || !Double.isFinite(cap) || cap < 0)
            return new Availability(TO_VERIFY, SIN_CORTE.equals(u.status()) ? "Sin cálculo de utilización todavía"
                : u.unassigned() ? "Sin turnos ni rotación conocida: no se conoce su capacidad de 56 días"
                : "Capacidad de 56 días no determinada");
        if (cap == 0) return new Availability(UNAVAILABLE, "Sin días de trabajo en los próximos 56 días");
        if (p56.status() == ShiftUtilization.Status.PROYECCION_INCOMPLETA)
            return new Availability(TO_VERIFY, "Semanas sin publicar en los próximos 56 días");
        Double pct = p56.utilization();
        if (pct == null || !Double.isFinite(pct) || pct < 0)
            return new Availability(TO_VERIFY, "Utilización de 56 días no determinada");
        if (pct > AVAILABLE_UP_TO + 1e-9) return new Availability(UNAVAILABLE, "Utilización mayor al 95 % en los próximos 56 días");
        return new Availability(AVAILABLE, null);
    }
    /** Causa real del conflicto de 56 días (una o varias); texto general si el corte no trae una causa conocida. */
    static String conflictReason(List<String> conflicts) {
        List<String> causes = new ArrayList<>();
        if (hasConflict(conflicts, ShiftUtilization.CROSSING_PREFIX)) causes.add("Turnos cruzados");
        if (hasConflict(conflicts, ShiftUtilization.OFF_DAYS_PREFIX)) causes.add("Turnos en días de descanso, de permiso o fuera de contrato");
        if (hasConflict(conflicts, ShiftUtilization.ROTATIONS_PREFIX)) causes.add("Puestos con rotaciones distintas");
        return (causes.isEmpty() ? "Conflictos en los turnos" : String.join("; ", causes)) + " en los próximos 56 días";
    }
    private static boolean hasConflict(List<String> conflicts, String prefix) {
        return conflicts != null && conflicts.stream().anyMatch(c -> c.startsWith(prefix));
    }
    /** Tope de utilización de 56 días para estar Disponible (Gerencia 18/12, confirmado 21/12: «menor o igual al 95 %»). */
    static final double AVAILABLE_UP_TO = UtilizationLevels.MODERATE_BELOW;
    /**
     * Utilización por turno de hoy a 7 y 56 días (horas de los turnos / capacidad de su calendario; {@link ShiftUtilization}).
     * status: estado del período de 56 días; level: nivel de Gerencia ({@link UtilizationLevels}) o null sin porcentaje.
     * published: subtotal de los días con plan publicado cuando el período está incompleto.
     */
    /** Estado de un colaborador que no está en el último corte. */
    static final String SIN_CORTE = "SIN_CORTE";
    public record Utilization(String rotation, LocalDate anchor, Double targetHours, boolean unassigned, String status, String level,
        ShiftUtilization.Period p7, ShiftUtilization.Period p56, ShiftUtilization.Period published,
        List<ShiftUtilization.PostHours> posts, List<LocalDate> emptyDays, List<String> conflicts, List<String> notes) {
        static Utilization of(ShiftUtilization.AgentResult r) {
            return new Utilization(r.rotation(), r.anchor(), r.targetHours(), r.unassigned(), r.p56().status().name(),
                UtilizationLevels.of(r.p56().utilization()), r.p7(), r.p56(), r.published(), r.posts(), r.emptyDays(), r.conflicts(), r.notes());
        }
        /** Colaborador fuera del último corte (o sin ningún corte todavía): sin datos, nunca 0 %. */
        static Utilization pending(LocalDate start, boolean noCut) {
            var p7 = new ShiftUtilization.Period(start, start.plusDays(ShiftUtilization.SHORT_DAYS - 1), ShiftUtilization.SHORT_DAYS, 0,
                null, 0, null, null, null, ShiftUtilization.Status.CAPACIDAD_NO_DETERMINADA);
            var p56 = new ShiftUtilization.Period(start, start.plusDays(ShiftUtilization.DAYS - 1), ShiftUtilization.DAYS, 0,
                null, 0, null, null, null, ShiftUtilization.Status.CAPACIDAD_NO_DETERMINADA);
            return new Utilization(null, null, null, false, SIN_CORTE, null, p7, p56, null, List.of(), List.of(), List.of(),
                List.of(noCut ? "Todavía no hay un corte de utilización: el primero se calcula al iniciar el sistema y luego a las 02:00 y 14:00."
                    : "No está en el último corte (ingreso o cambio posterior): se calcula en el próximo corte."));
        }
        /**
         * Porcentaje certificado del período: calculado o sobreasignado, sin conflictos ni plan incompleto, con capacidad
         * positiva y horas y porcentaje finitos no negativos (un 0 % sin capacidad es desconocido, no cero).
         */
        boolean certified() {
            Double pct = p56.utilization(), cap = p56.capacity();
            return pct != null && Double.isFinite(pct) && pct >= 0 && cap != null && Double.isFinite(cap) && cap > 0
                && Double.isFinite(p56.scheduled()) && p56.scheduled() >= 0
                && ("CALCULADO".equals(status) || "SOBREASIGNACION".equals(status));
        }
    }
    /**
     * utilization56: utilización general de 56 días = horas asignadas totales / horas disponibles totales × 100 de los ADS
     * con porcentaje certificado (decisión de Gerencia del 17/12/2026; no es el promedio de los porcentajes); unassigned: sin turnos en los 56 días; overloaded: más de 100 %; undetermined: capacidad no determinada,
     * no aplica o fuera del último corte; incomplete: proyección incompleta; conflicts: a revisar; unscheduled56: horas sin programar de los
     * ADS con porcentaje certificado; evaluable: personas con porcentaje certificado (la base de utilization56 y overloaded);
     * toVerify: disponibilidad por verificar.
     */
    public record Summary(int people, long available, Double idAverage, Double utilization56, long unassigned, long overloaded,
        long undetermined, long incomplete, long conflicts, double unscheduled56, long evaluable, long toVerify) {}
    /** genders: códigos de género tal como los envía SIC:DHO; la pantalla los traduce (M/F). */
    /** Cliente, Punto y Puesto donde el agente tiene turnos publicados o cerrados de hoy a 56 días (filtros de la pantalla). */
    public record Place(String clientId, String client, String pointId, String point, String postId, String post) {}
    /** places: combinaciones Cliente/Punto/Puesto para los filtros en cascada. */
    public record Options(List<Option> companies, List<Option> roles, List<Option> cities, List<Option> skills, List<Option> genders, List<Place> places) {}
    /** cut: último corte de utilización mostrado (02:00 o 14:00) o null si todavía no hay ninguno. */
    public record Report(LocalDate weekStart, LocalDate weekEnd, LocalDate utilizationStart, LocalDate end56, double referenceHours, long total,
        int page, int size, Summary summary, Options options, List<Person> items, UtilizationCutStore.CutInfo cut) {}
    public record History(String post, Instant startsAt, Instant endsAt, String status) {}
    public record Detail(Person person, List<History> history) {}
    record Dataset(LocalDate week, LocalDate start, List<Person> people, Map<UUID,List<Place>> places, UtilizationCutStore.CutInfo cut) {}
    /**
     * Rango decimal inclusivo de 0 a max con hasta dos decimales: ID (0 a 10) y nivel de habilidad (0 a 5).
     * Con algún límite, un valor faltante no entra.
     */
    record DecimalRange(BigDecimal from, BigDecimal to) {
        static DecimalRange parse(String from, String to, int max, String label) {
            BigDecimal f=bound(from,max,label), t=bound(to,max,label);
            if(f!=null&&t!=null&&f.compareTo(t)>0) throw new BadRequestException("Rango de "+label+": Desde no puede superar Hasta.");
            return new DecimalRange(f,t);
        }
        private static BigDecimal bound(String value, int max, String label) {
            if(value==null||value.isBlank())return null;
            String v=value.trim().replace(',','.');
            if(!v.matches("\\d{1,2}(\\.\\d{1,"+(max==5?3:2)+"})?")||new BigDecimal(v).compareTo(BigDecimal.valueOf(max))>0)
                throw new BadRequestException(label+": Desde y Hasta deben ser números de 0 a "+max+" con hasta "+(max==5?"tres":"dos")+" decimales.");
            return new BigDecimal(v);
        }
        boolean empty() { return from==null&&to==null; }
        boolean contains(BigDecimal value) {
            if(empty())return true;
            return value!=null&&(from==null||value.compareTo(from)>=0)&&(to==null||value.compareTo(to)<=0);
        }
    }
    record Ranges(Integer ageFrom, Integer ageTo, Integer serviceFrom, Integer serviceTo, String serviceUnit) {
        static Ranges parse(String ageFrom, String ageTo, String serviceFrom, String serviceTo, String serviceUnit) {
            Integer af=bound(ageFrom), at=bound(ageTo), sf=bound(serviceFrom), st=bound(serviceTo);
            String unit=serviceUnit==null||serviceUnit.isBlank()?"YEARS":serviceUnit;
            if(!Set.of("DAYS","MONTHS","YEARS").contains(unit)) throw new BadRequestException("La unidad de Rango de servicio debe ser DAYS, MONTHS o YEARS.");
            if(af!=null&&at!=null&&af>at) throw new BadRequestException("Rango de edad: Desde no puede superar Hasta.");
            if(sf!=null&&st!=null&&sf>st) throw new BadRequestException("Rango de servicio: Desde no puede superar Hasta.");
            return new Ranges(af,at,sf,st,unit);
        }
        private static Integer bound(String value) {
            if(value==null||value.isBlank())return null;
            try {
                if(!value.matches("[0-9]+"))throw new NumberFormatException();
                return Integer.valueOf(value);
            }catch(NumberFormatException e){throw new BadRequestException("Desde y Hasta deben ser números enteros no negativos.");}
        }
        boolean matches(Person person) {
            Long service=switch(serviceUnit){case "DAYS"->person.serviceDays;case "MONTHS"->person.serviceMonths;default->person.serviceYears;};
            return within(person.ageYears,ageFrom,ageTo)&&within(service,serviceFrom,serviceTo);
        }
        private static boolean within(Long value,Integer from,Integer to){
            return from==null&&to==null || value!=null&&(from==null||value>=from)&&(to==null||value<=to);
        }
    }

    @GET @Transactional
    public Report list(@QueryParam("weekStart") String date, @QueryParam("q") String q,
        @QueryParam("companyId") UUID companyId, @QueryParam("role") String role, @QueryParam("city") String city,
        @QueryParam("idFrom") String idFrom, @QueryParam("idTo") String idTo, @QueryParam("skill") String skill,
        @QueryParam("skillFrom") String skillFrom, @QueryParam("skillTo") String skillTo, @QueryParam("availability") String availability,
        @QueryParam("clientId") UUID clientId, @QueryParam("pointId") UUID pointId, @QueryParam("postId") UUID postId,
        @QueryParam("ageFrom") String ageFrom, @QueryParam("ageTo") String ageTo,
        @QueryParam("serviceFrom") String serviceFrom, @QueryParam("serviceTo") String serviceTo,
        @QueryParam("serviceUnit") String serviceUnit, @QueryParam("gender") String gender,
        @QueryParam("page") @DefaultValue("0") int page, @QueryParam("size") @DefaultValue("50") int size) {
        Ranges ranges=Ranges.parse(ageFrom,ageTo,serviceFrom,serviceTo,serviceUnit);
        DecimalRange idRange=DecimalRange.parse(idFrom,idTo,10,"ID");
        DecimalRange skillRange=DecimalRange.parse(skillFrom,skillTo,5,"habilidad");
        if (!skillRange.empty()&&text(skill).isBlank()) throw new BadRequestException("Seleccione la habilidad para filtrar por nivel.");
        if (page < 0 || size < 1 || size > 500) throw new BadRequestException("Paginación inválida: tamaño entre 1 y 500.");
        if (companyId != null) scope.requireCompany(companyId);
        if (!Set.of("", "AVAILABLE", "UNAVAILABLE", "TO_VERIFY", "UNASSIGNED", "OVERLOADED").contains(text(availability)))
            throw new BadRequestException("Filtro de disponibilidad inválido.");
        Dataset data = load(week(date), null);
        List<Person> filtered = data.people.stream().filter(p -> matches(p,q,companyId,role,city,skillRange.empty()?skill:"",availability)&&idRange.contains(p.idScore)
            &&matchesSkillLevel(p,skill,skillRange)&&ranges.matches(p)
            &&matchesGender(p,gender)&&matchesPlace(data.places.get(p.id),clientId,pointId,postId)).toList();
        int from = (int)Math.min((long)page * size, filtered.size());
        return new Report(data.week, data.week.plusDays(6), data.start, data.start.plusDays(ShiftUtilization.DAYS - 1), REFERENCE_HOURS, filtered.size(), page, size,
            summarize(filtered), options(data.people,data.places), filtered.subList(from, Math.min(from + size, filtered.size())), data.cut);
    }

    @GET @Path("/{employeeId}") @Transactional
    public Detail detail(@PathParam("employeeId") UUID id, @QueryParam("weekStart") String date) {
        EmployeeOperationalSnapshot employee = EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2", tenant.instanceCountryId(), id).firstResult();
        if (employee == null) throw new NotFoundException();
        scope.requireCompany(employee.companyId);
        Person person = load(week(date), id).people.stream().findFirst().orElseThrow(NotFoundException::new);
        List<Object[]> rows = assignmentQuery(" and coalesce(a.actualEmployeeId,a.employeeId)=:employee and s.startsAt<=:now order by s.startsAt desc, a.id")
            .setParameter("employee",id).setParameter("now",Instant.now()).setMaxResults(12).getResultList();
        return new Detail(person, rows.stream().map(r -> new History((String)r[2], ((ShiftOccurrenceEntity)r[1]).startsAt,
            ((ShiftOccurrenceEntity)r[1]).endsAt, ((OperationalAssignmentEntity)r[0]).status)).toList());
    }

    private Dataset load(LocalDate week, UUID employeeId) {
        UUID tenantId = tenant.instanceCountryId();
        Set<UUID> companies = scope.allowedCompanyIds();
        if (companies.isEmpty()) return new Dataset(week,LocalDate.now(ZONE),List.of(),Map.of(),null);
        List<EmployeeOperationalSnapshot> employees = employeeId == null ? EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and companyId in ?2 and employmentStatus='ACTIVE' order by fullName, employeeId",tenantId,companies)
            : EmployeeOperationalSnapshot.list("instanceCountryId=?1 and companyId in ?2 and employmentStatus='ACTIVE' and employeeId=?3",tenantId,companies,employeeId);
        UtilizationCutStore.CutInfo cut = cuts.latest();
        if (employees.isEmpty()) return new Dataset(week,cut==null?LocalDate.now(ZONE):cut.periodStart(),List.of(),Map.of(),cut);
        Instant from = week.atStartOfDay(ZONE).toInstant(), to = week.plusDays(7).atStartOfDay(ZONE).toInstant();
        Set<UUID> ids = employees.stream().map(e -> e.employeeId).collect(Collectors.toSet());
        Map<UUID,String> names = Company.<Company>list("instanceCountryId=?1 and id in ?2",tenantId,companies).stream().collect(Collectors.toMap(c->c.id,c->c.name));
        Map<UUID,EmployeeSkills> skills = skillProfiles.employees(ids);
        Map<UUID,List<EmployeeUnavailabilitySnapshot>> unavailable = EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",tenantId,ids,to,from)
            .stream().collect(Collectors.groupingBy(u->u.employeeId));
        Set<UUID> transfers = EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list(
            "instanceCountryId=?1 and employeeId in ?2 and status in ('PENDING_ACCEPTANCE','ACCEPTED_PENDING_EFFECTIVE')",tenantId,ids)
            .stream().map(t->t.employeeId).collect(Collectors.toSet());
        // Turnos publicados de la semana elegida (horas, turnos y ciudades) y de hoy a 56 días (Cliente, Punto y Puesto de
        // los filtros). La utilización sale del último corte automático (02:00 o 14:00), el mismo que lee Subutilización.
        LocalDate start = LocalDate.now(ZONE);
        Instant today0 = start.atStartOfDay(ZONE).toInstant();
        Instant lookFrom = min(from, today0);
        Instant to56 = max(to, start.plusDays(ShiftUtilization.DAYS).atStartOfDay(ZONE).toInstant());
        List<Object[]> assignments = assignmentQuery(" and s.startsAt<:to and s.endsAt>:from and coalesce(a.actualEmployeeId,a.employeeId) in :employees")
            .setParameter("to",to56).setParameter("from",lookFrom).setParameter("employees",ids).getResultList();
        Map<UUID,Map<UUID,ShiftOccurrenceEntity>> shifts = new HashMap<>();
        Map<UUID,Set<String>> cities = new HashMap<>();
        // Puestos con turno publicado de hoy a 56 días: Cliente, Punto y Puesto de los filtros.
        Map<UUID,Set<UUID>> postsAhead = new HashMap<>();
        for (Object[] row : assignments) {
            OperationalAssignmentEntity a = (OperationalAssignmentEntity)row[0];
            ShiftOccurrenceEntity s = (ShiftOccurrenceEntity)row[1];
            if (s.postId != null && s.endsAt.isAfter(today0) && s.startsAt.isBefore(to56))
                postsAhead.computeIfAbsent(a.effectiveEmployeeId(), k->new HashSet<>()).add(s.postId);
            if (!s.startsAt.isBefore(to) || !s.endsAt.isAfter(from)) continue;
            shifts.computeIfAbsent(a.effectiveEmployeeId(), k->new HashMap<>()).put(s.id,s);
            if (row[3] != null && !row[3].toString().isBlank()) cities.computeIfAbsent(a.effectiveEmployeeId(),k->new TreeSet<>()).add(row[3].toString());
        }
        Map<UUID,UtilizationCutStore.AgentSnapshot> results = cut == null ? Map.of() : cuts.results(cut.id(), ids);
        LocalDate utilizationStart = cut == null ? start : cut.periodStart();
        List<Person> people = new ArrayList<>();
        LocalDate today=LocalDate.now(ZONE);
        for (EmployeeOperationalSnapshot e : employees) {
            Collection<ShiftOccurrenceEntity> assigned = shifts.getOrDefault(e.employeeId,Map.of()).values();
            double hours = assigned.stream().mapToDouble(s->overlapHours(s.startsAt,s.endsAt,from,to)).sum();
            List<Unavailability> absences = unavailable.getOrDefault(e.employeeId,List.of()).stream()
                .sorted(Comparator.comparing(u->u.startsAt)).map(u->new Unavailability(u.type,u.startsAt,u.endsAt,u.sourceReasonLabel)).toList();
            boolean transfer = transfers.contains(e.employeeId);
            UtilizationCutStore.AgentSnapshot snapshot = results.get(e.employeeId);
            Utilization u = snapshot == null ? Utilization.pending(utilizationStart, cut == null) : Utilization.of(snapshot.result());
            // Permiso: solo en su período (la semana consultada). Sus horas ya se descuentan de la capacidad de 56 días en el motor.
            Availability availability = availability(u, !absences.isEmpty(), transfer);
            people.add(new Person(e.employeeId,e.fullName,e.identificationNumber,e.roleCode,e.companyId,names.getOrDefault(e.companyId,"—"),
                e.corporateEmail,e.mobilePhone,e.idScore,hours,assigned.size(),availability.available(),
                List.copyOf(cities.getOrDefault(e.employeeId,Set.of())),skills(skills.get(e.employeeId)),absences,transfer,
                e.birthDate,e.employmentStartDate,completed(e.birthDate,today,ChronoUnit.YEARS),
                completed(e.employmentStartDate,today,ChronoUnit.DAYS),completed(e.employmentStartDate,today,ChronoUnit.MONTHS),completed(e.employmentStartDate,today,ChronoUnit.YEARS),u,
                text(e.genero).isEmpty()?null:e.genero.trim(),availability.state(),availability.reason(),skills.get(e.employeeId)==null?null:skills.get(e.employeeId).source));
        }
        people.sort(Comparator.comparing((Person p)->normalize(p.name)).thenComparing(p->p.id));
        Map<UUID,Place> placeByPost = placesOf(postsAhead.values().stream().flatMap(Set::stream).collect(Collectors.toSet()));
        Map<UUID,List<Place>> places = new HashMap<>();
        postsAhead.forEach((employee,postIds) -> places.put(employee,postIds.stream().map(placeByPost::get).filter(Objects::nonNull).toList()));
        return new Dataset(week,utilizationStart,List.copyOf(people),places,cut);
    }

    /** Puesto → Punto → Cliente (vía el servicio del punto). Un puesto de coordinación no tiene punto ni cliente. */
    private Map<UUID,Place> placesOf(Set<UUID> postIds) {
        Map<UUID,Place> out = new HashMap<>();
        if (postIds.isEmpty()) return out;
        List<?> rows = em.createNativeQuery("select cast(po.id as varchar),po.code,po.name,cast(p.id as varchar),p.name,cast(cl.id as varchar),cl.name"
            + " from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id"
            + " left join service s on s.id=p.service_id and s.instance_country_id=p.instance_country_id"
            + " left join client cl on cl.id=s.client_id and cl.instance_country_id=s.instance_country_id"
            + " where po.instance_country_id=:t and po.id in (:ids)")
            .setParameter("t",tenant.instanceCountryId()).setParameter("ids",postIds).getResultList();
        for (Object value : rows) {
            Object[] r = (Object[])value;
            String code = Objects.toString(r[1],"").trim(), name = Objects.toString(r[2],"").trim();
            String post = code.isEmpty() ? name : name.isEmpty() ? code : code + " · " + name;
            out.put(UUID.fromString(r[0].toString()), new Place(r[5]==null?null:r[5].toString(), r[6]==null?null:r[6].toString(),
                r[3].toString(), Objects.toString(r[4],"—"), r[0].toString(), post));
        }
        return out;
    }

    private static Instant min(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
    private static Instant max(Instant a, Instant b) { return a.isAfter(b) ? a : b; }

    private jakarta.persistence.TypedQuery<Object[]> assignmentQuery(String suffix) {
        return em.createQuery("select a,s,coalesce(p.name,cp.name,'—'),pt.city from OperationalAssignmentEntity a "
            + "join ShiftOccurrenceEntity s on s.id=a.shiftOccurrenceId and s.instanceCountryId=a.instanceCountryId "
            + "join AssignmentPlanEntity plan on plan.id=a.assignmentPlanId and plan.instanceCountryId=a.instanceCountryId "
            + "left join PostEntity p on p.id=s.postId and p.instanceCountryId=a.instanceCountryId "
            + "left join PointEntity pt on pt.id=p.pointId and pt.instanceCountryId=a.instanceCountryId "
            + "left join CoordinationPost cp on cp.id=s.coordinationPostId and cp.instanceCountryId=a.instanceCountryId "
            + "where a.instanceCountryId=:tenant and plan.companyId in :companies and plan.status in ('PUBLISHED','CLOSED') and a.status<>'REMOVED'" + suffix,Object[].class)
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("companies",scope.allowedCompanyIds());
    }

    static LocalDate week(String value) {
        try { return LocalDate.parse(value).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }
        catch (RuntimeException e) { throw new BadRequestException("Seleccione una fecha válida para la semana."); }
    }
    static Long completed(LocalDate start,LocalDate today,ChronoUnit unit){
        return start==null||start.isAfter(today)?null:unit.between(start,today);
    }
    static double overlapHours(Instant start, Instant end, Instant from, Instant to) {
        Instant a = start.isAfter(from)?start:from, b = end.isBefore(to)?end:to;
        return b.isAfter(a)?Duration.between(a,b).toMillis()/3600000d:0;
    }
    /** Nivel de la habilidad elegida dentro del rango (0 a 5). Sin rango, el filtro de habilidad pide nivel mayor a 0 (matches). */
    static boolean matchesSkillLevel(Person p,String skill,DecimalRange range) {
        if (range.empty()) return true;
        return p.skills.stream().anyMatch(s->s.code.equals(skill)&&range.contains(s.level));
    }
    /** Cliente, Punto y Puesto se cumplen en un mismo puesto donde el agente tiene turno de hoy a 56 días. */
    static boolean matchesPlace(List<Place> places,UUID client,UUID point,UUID post) {
        if (client==null&&point==null&&post==null) return true;
        return places!=null&&places.stream().anyMatch(x->(client==null||client.toString().equals(x.clientId()))
            &&(point==null||point.toString().equals(x.pointId()))&&(post==null||post.toString().equals(x.postId())));
    }
    static boolean matches(Person p,String q,UUID company,String role,String city,String skill,String availability) {
        if (!text(q).isEmpty() && !normalize(p.name+" "+text(p.identificationNumber)).contains(normalize(q.trim()))) return false;
        if (company!=null&&!company.equals(p.companyId)) return false;
        if (!text(role).isEmpty()&&!role.equals(p.role)) return false;
        if (!text(city).isEmpty()&&!p.cities.contains(city)) return false;
        if (!text(skill).isEmpty()&&p.skills.stream().noneMatch(s->s.code.equals(skill)&&s.level!=null&&s.level.signum()>0)) return false;
        return switch(text(availability)) {
            case "AVAILABLE" -> AVAILABLE.equals(p.availability);
            case "UNAVAILABLE" -> UNAVAILABLE.equals(p.availability);
            case "TO_VERIFY" -> TO_VERIFY.equals(p.availability);
            case "UNASSIGNED" -> p.utilization.unassigned();
            case "OVERLOADED" -> "SOBREASIGNACION".equals(p.utilization.status());
            default -> true;
        };
    }
    /** Género: el código guardado (sin traducir), comparado sin mayúsculas ni espacios. Vacío no filtra. */
    static boolean matchesGender(Person p,String gender) {
        return text(gender).isEmpty() || p.genero!=null && p.genero.trim().equalsIgnoreCase(gender.trim());
    }
    /** Indicadores del personal filtrado. El % promedio solo usa resultados certificados (no clasifica la falta de datos). */
    static Summary summarize(List<Person> people) {
        var scores = people.stream().map(Person::idScore).filter(Objects::nonNull).mapToDouble(BigDecimal::doubleValue).average();
        List<Utilization> certified = people.stream().map(Person::utilization).filter(Utilization::certified).toList();
        // Ponderada por horas: Σ horas asignadas / Σ capacidad (no el promedio de los porcentajes individuales).
        double scheduled = certified.stream().mapToDouble(u->u.p56().scheduled()).sum();
        double capacity = certified.stream().mapToDouble(u->u.p56().capacity()==null?0:u.p56().capacity()).sum();
        long undetermined = people.stream().filter(p->Set.of("CAPACIDAD_NO_DETERMINADA","NO_APLICA",SIN_CORTE).contains(p.utilization.status())).count();
        return new Summary(people.size(),people.stream().filter(Person::available).count(),scores.isPresent()?scores.getAsDouble():null,
            capacity>0?scheduled/capacity*100:null,people.stream().filter(p->p.utilization.unassigned()).count(),
            people.stream().filter(p->"SOBREASIGNACION".equals(p.utilization.status())).count(),undetermined,
            people.stream().filter(p->"PROYECCION_INCOMPLETA".equals(p.utilization.status())).count(),
            people.stream().filter(p->"REVISAR_CONFLICTO".equals(p.utilization.status())).count(),
            certified.stream().mapToDouble(u->u.p56().unscheduled()==null?0:u.p56().unscheduled()).sum(),
            certified.size(),people.stream().filter(p->TO_VERIFY.equals(p.availability)).count());
    }
    private static Options options(List<Person> people, Map<UUID,List<Place>> byEmployee) {
        Map<String,String> companies = new TreeMap<>(), roles = new TreeMap<>(), cities = new TreeMap<>(), skills = new TreeMap<>(), genders = new TreeMap<>();
        for(Person p:people) {
            companies.put(p.companyId.toString(),p.company); roles.put(p.role,p.role);
            p.cities.forEach(c->cities.put(c,c)); p.skills.forEach(s->skills.put(s.code,s.label));
            if(p.genero!=null) genders.put(p.genero,p.genero);
        }
        List<Place> places = byEmployee.values().stream().flatMap(List::stream).distinct()
            .sorted(Comparator.comparing((Place x)->Objects.toString(x.client(),"")).thenComparing(Place::point).thenComparing(Place::post)).toList();
        return new Options(options(companies),options(roles),options(cities),options(skills),options(genders),places);
    }
    private static List<Option> options(Map<String,String> values) {
        return values.entrySet().stream().map(e->new Option(e.getKey(),e.getValue())).sorted(Comparator.comparing(Option::label)).toList();
    }
    private static List<Skill> skills(EmployeeSkills s) {
        if(s==null)return List.of();
        return List.of(new Skill("ACCESS","Control de acceso",s.skillAccess), new Skill("PATROL","Patrullas operativas",s.skillPatrol),
            new Skill("CRITERION","Criterio operativo",s.skillObservation),new Skill("TACTICAL","Condición táctica",s.skillTactical),
            new Skill("CUSTOMER","Atención al cliente",s.skillCustomer),new Skill("PORTE","Porte Cajamarca",s.skillCommunication),
            new Skill("ATTENDANCE","Asistencia",s.skillDiscipline),new Skill("LEADERSHIP","Liderazgo",s.skillResponse));
    }
    static String normalize(String value) { return Normalizer.normalize(text(value),Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT); }
    private static String text(String value) { return value==null?"":value; }
}
