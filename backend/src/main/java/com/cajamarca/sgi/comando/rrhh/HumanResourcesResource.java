package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.operations.PostEntity;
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

    public record Option(String value, String label) {}
    public record Skill(String code, String label, BigDecimal level) {}
    public record Unavailability(String type, Instant startsAt, Instant endsAt, String reason) {}
    public record Person(UUID id, String name, String identificationNumber, String role, UUID companyId,
        String company, String corporateEmail, String mobilePhone, BigDecimal idScore, double assignedHours,
        int scheduledShifts, boolean available, List<String> cities, List<Skill> skills,
        List<Unavailability> unavailability, boolean transferPending, LocalDate birthDate, LocalDate employmentStartDate,
        Long ageYears, Long serviceDays, Long serviceMonths, Long serviceYears, Utilization utilization, String genero) {}
    /** Resultado del Motor de Utilización (MUP V1.10) a 7 y 56 días desde el inicio de la semana. */
    public record Utilization(String rotation, LocalDate anchor, Double targetHours, double fraction,
        UtilizationEngine.Metric m7, UtilizationEngine.Metric m56, List<String> issues, List<String> alerts,
        List<UtilizationEngine.Share> posts) {}
    /** utilization7 y utilization56: IU nominal promedio (%) del personal con cálculo válido; unassigned: sin puesto en 56 días;
     *  overloaded: aporte total mayor a 1; free7 y pool7: saldo total y saldo 6-2 en 7 días (h). */
    public record Summary(int people, long available, Double idAverage, Double utilization7, Double utilization56,
        long unassigned, long overloaded, long invalid, double free7, double pool7) {}
    /** genders: códigos de género tal como los envía SIC:DHO; la pantalla los traduce (M/F). */
    public record Options(List<Option> companies, List<Option> roles, List<Option> cities, List<Option> skills, List<Option> genders) {}
    public record Report(LocalDate weekStart, LocalDate weekEnd, LocalDate utilizationStart, LocalDate end56, double referenceHours, long total,
        int page, int size, Summary summary, Options options, List<Person> items, List<String> utilizationErrors) {}
    public record History(String post, Instant startsAt, Instant endsAt, String status) {}
    public record Detail(Person person, List<History> history) {}
    record Dataset(LocalDate week, LocalDate start, List<Person> people, List<String> errors) {}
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
        @QueryParam("id") String score, @QueryParam("skill") String skill, @QueryParam("availability") String availability,
        @QueryParam("ageFrom") String ageFrom, @QueryParam("ageTo") String ageTo,
        @QueryParam("serviceFrom") String serviceFrom, @QueryParam("serviceTo") String serviceTo,
        @QueryParam("serviceUnit") String serviceUnit, @QueryParam("gender") String gender,
        @QueryParam("page") @DefaultValue("0") int page, @QueryParam("size") @DefaultValue("50") int size) {
        Ranges ranges=Ranges.parse(ageFrom,ageTo,serviceFrom,serviceTo,serviceUnit);
        if (page < 0 || size < 1 || size > 500) throw new BadRequestException("Paginación inválida: tamaño entre 1 y 500.");
        if (companyId != null) scope.requireCompany(companyId);
        if (!Set.of("", "0", "6.5", "7.5", "8.5", "9.5").contains(text(score)))
            throw new BadRequestException("Filtro ID inválido.");
        if (!Set.of("", "AVAILABLE", "UNAVAILABLE", "UNASSIGNED", "OVERLOADED").contains(text(availability)))
            throw new BadRequestException("Filtro de disponibilidad inválido.");
        Dataset data = load(week(date), null);
        List<Person> filtered = data.people.stream().filter(p -> matches(p,q,companyId,role,city,score,skill,availability)&&ranges.matches(p)&&matchesGender(p,gender)).toList();
        int from = (int)Math.min((long)page * size, filtered.size());
        return new Report(data.week, data.week.plusDays(6), data.start, data.start.plusDays(55), REFERENCE_HOURS, filtered.size(), page, size,
            summarize(filtered), options(data.people), filtered.subList(from, Math.min(from + size, filtered.size())),
            data.errors.size() > 50 ? data.errors.subList(0, 50) : data.errors);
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
        if (companies.isEmpty()) return new Dataset(week,LocalDate.now(ZONE),List.of(),List.of());
        List<EmployeeOperationalSnapshot> employees = employeeId == null ? EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and companyId in ?2 and employmentStatus='ACTIVE' order by fullName, employeeId",tenantId,companies)
            : EmployeeOperationalSnapshot.list("instanceCountryId=?1 and companyId in ?2 and employmentStatus='ACTIVE' and employeeId=?3",tenantId,companies,employeeId);
        if (employees.isEmpty()) return new Dataset(week,LocalDate.now(ZONE),List.of(),List.of());
        Instant from = week.atStartOfDay(ZONE).toInstant(), to = week.plusDays(7).atStartOfDay(ZONE).toInstant();
        Set<UUID> ids = employees.stream().map(e -> e.employeeId).collect(Collectors.toSet());
        Map<UUID,String> names = Company.<Company>list("instanceCountryId=?1 and id in ?2",tenantId,companies).stream().collect(Collectors.toMap(c->c.id,c->c.name));
        Map<UUID,EmployeeSkillSnapshot> skills = EmployeeSkillSnapshot.<EmployeeSkillSnapshot>list("instanceCountryId=?1 and employeeId in ?2",tenantId,ids)
            .stream().collect(Collectors.toMap(s->s.employeeId,s->s));
        Map<UUID,List<EmployeeUnavailabilitySnapshot>> unavailable = EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",tenantId,ids,to,from)
            .stream().collect(Collectors.groupingBy(u->u.employeeId));
        Set<UUID> transfers = EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list(
            "instanceCountryId=?1 and employeeId in ?2 and status in ('PENDING_ACCEPTANCE','ACCEPTED_PENDING_EFFECTIVE')",tenantId,ids)
            .stream().map(t->t.employeeId).collect(Collectors.toSet());
        // Turnos publicados: la semana elegida (horas y turnos) y, para el Motor de Utilización, de hoy a 56 días más los
        // 21 días previos que ubican la fase de cada rotación.
        LocalDate start = LocalDate.now(ZONE);
        Instant lookFrom = min(from, start.minusDays(UtilizationEngine.LOOKBACK_DAYS).atStartOfDay(ZONE).toInstant());
        Instant to56 = max(to, start.plusDays(56).atStartOfDay(ZONE).toInstant());
        List<Object[]> assignments = assignmentQuery(" and s.startsAt<:to and s.endsAt>:from and coalesce(a.actualEmployeeId,a.employeeId) in :employees")
            .setParameter("to",to56).setParameter("from",lookFrom).setParameter("employees",ids).getResultList();
        Map<UUID,Map<UUID,ShiftOccurrenceEntity>> shifts = new HashMap<>();
        Map<UUID,Map<UUID,ShiftOccurrenceEntity>> horizon = new HashMap<>();
        Map<UUID,Set<String>> cities = new HashMap<>();
        for (Object[] row : assignments) {
            OperationalAssignmentEntity a = (OperationalAssignmentEntity)row[0];
            ShiftOccurrenceEntity s = (ShiftOccurrenceEntity)row[1];
            horizon.computeIfAbsent(a.effectiveEmployeeId(), k->new HashMap<>()).put(s.id,s);
            if (!s.startsAt.isBefore(to) || !s.endsAt.isAfter(from)) continue;
            shifts.computeIfAbsent(a.effectiveEmployeeId(), k->new HashMap<>()).put(s.id,s);
            if (row[3] != null && !row[3].toString().isBlank()) cities.computeIfAbsent(a.effectiveEmployeeId(),k->new TreeSet<>()).add(row[3].toString());
        }
        Map<UUID,List<EmployeeUnavailabilitySnapshot>> absences56 = EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",tenantId,ids,to56,lookFrom)
            .stream().collect(Collectors.groupingBy(u->u.employeeId));
        UtilizationEngine.Result mup = utilization(start, employees, horizon, absences56, publishedDays(start, companies));
        List<Person> people = new ArrayList<>();
        LocalDate today=LocalDate.now(ZONE);
        for (EmployeeOperationalSnapshot e : employees) {
            Collection<ShiftOccurrenceEntity> assigned = shifts.getOrDefault(e.employeeId,Map.of()).values();
            double hours = assigned.stream().mapToDouble(s->overlapHours(s.startsAt,s.endsAt,from,to)).sum();
            List<Unavailability> absences = unavailable.getOrDefault(e.employeeId,List.of()).stream()
                .sorted(Comparator.comparing(u->u.startsAt)).map(u->new Unavailability(u.type,u.startsAt,u.endsAt,u.sourceReasonLabel)).toList();
            boolean transfer = transfers.contains(e.employeeId);
            UtilizationEngine.AgentResult r = mup.agents().get(e.employeeId.toString());
            Utilization u = new Utilization(r.rot(),r.anchor(),r.target(),r.fraction(),r.m7(),r.m56(),r.issues(),r.alerts(),r.posts());
            // Disponible: con saldo en los 7 días (o sin puesto asignado), sin permisos en la semana ni transferencia pendiente.
            boolean free = r.m7() != null && (r.m7().cap() == null || r.m7().free() != null && r.m7().free() > 0);
            people.add(new Person(e.employeeId,e.fullName,e.identificationNumber,e.roleCode,e.companyId,names.getOrDefault(e.companyId,"—"),
                e.corporateEmail,e.mobilePhone,e.idScore,hours,assigned.size(),free&&absences.isEmpty()&&!transfer,
                List.copyOf(cities.getOrDefault(e.employeeId,Set.of())),skills(skills.get(e.employeeId)),absences,transfer,
                e.birthDate,e.employmentStartDate,completed(e.birthDate,today,ChronoUnit.YEARS),
                completed(e.employmentStartDate,today,ChronoUnit.DAYS),completed(e.employmentStartDate,today,ChronoUnit.MONTHS),completed(e.employmentStartDate,today,ChronoUnit.YEARS),u,
                text(e.genero).isEmpty()?null:e.genero.trim()));
        }
        people.sort(Comparator.comparing((Person p)->normalize(p.name)).thenComparing(p->p.id));
        return new Dataset(week,start,List.copyOf(people),mup.errors());
    }

    /**
     * Pasos 1 a 5 del Motor de Utilización con los turnos publicados: puestos (formato, rotación, FHE), agentes con sus
     * horas por puesto en los días medidos, cruce con la nómina (también quienes no tienen turnos), capacidad y utilización
     * de hoy a 7 y 56 días. Días medidos: los de semanas con plan publicado o cerrado de la compañía del agente, desde un
     * ciclo atrás hasta 56 días adelante; ahí su aporte es exacto (sus horas / su capacidad) y se proyecta al horizonte.
     * Puesto sin rotación de planificación: se deduce del formato. Puesto de coordinación: su formato y rotación, con el FHE sugerido.
     */
    private UtilizationEngine.Result utilization(LocalDate start, List<EmployeeOperationalSnapshot> employees,
            Map<UUID,Map<UUID,ShiftOccurrenceEntity>> horizon, Map<UUID,List<EmployeeUnavailabilitySnapshot>> absences,
            Map<UUID,Set<LocalDate>> published) {
        UUID tenantId = tenant.instanceCountryId();
        Set<UUID> postIds = new HashSet<>(), coordinationIds = new HashSet<>();
        horizon.values().forEach(m -> m.values().forEach(s -> { if (s.coordinationPostId != null) coordinationIds.add(s.coordinationPostId); else if (s.postId != null) postIds.add(s.postId); }));
        List<UtilizationEngine.Post> posts = new ArrayList<>();
        if (!postIds.isEmpty()) {
            Map<UUID,String> cycles = PostPlanningCycleSnapshot.<PostPlanningCycleSnapshot>list("instanceCountryId=?1 and postId in ?2",tenantId,postIds)
                .stream().collect(Collectors.toMap(c->c.postId,c->c.rotationCode,(x,y)->x));
            for (PostEntity p : PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2",tenantId,postIds)) {
                String rot = cycles.get(p.id);
                if (rot == null || !UtilizationEngine.ROT.containsKey(rot)) rot = UtilizationEngine.rotationFromFormat(p.format);
                posts.add(new UtilizationEngine.Post(p.id.toString(),p.code+" · "+p.name,p.pointId.toString(),p.format,rot,p.fhe==null?null:p.fhe.doubleValue()));
            }
        }
        if (!coordinationIds.isEmpty())
            for (CoordinationPost c : CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and id in ?2",tenantId,coordinationIds))
                posts.add(new UtilizationEngine.Post(c.id.toString(),c.code+" · "+c.name,"COORDINACION:"+c.id,c.format,c.rotation,UtilizationEngine.defaultFhe(c.format,c.rotation)));
        List<UtilizationEngine.Agent> agents = new ArrayList<>();
        List<UtilizationEngine.Link> links = new ArrayList<>();
        List<UtilizationEngine.Absence> unavailable = new ArrayList<>();
        for (EmployeeOperationalSnapshot e : employees) {
            String id = e.employeeId.toString();
            Set<LocalDate> worked = new TreeSet<>(), measured = published.getOrDefault(e.companyId,Set.of());
            List<Double> durations = new ArrayList<>();
            Map<UUID,Double> hours = new LinkedHashMap<>();
            for (ShiftOccurrenceEntity s : horizon.getOrDefault(e.employeeId,Map.of()).values()) {
                LocalDate day = s.localDate != null ? s.localDate : LocalDate.ofInstant(s.startsAt,ZONE);
                if (day.isBefore(start.minusDays(UtilizationEngine.LOOKBACK_DAYS)) || !day.isBefore(start.plusDays(56))) continue;
                worked.add(day);
                double length = Duration.between(s.startsAt,s.endsAt).toMinutes()/60d;
                durations.add(length);
                if (measured.contains(day) && length > 0 && s.targetId() != null) hours.merge(s.targetId(),length,Double::sum);
            }
            hours.forEach((post,h) -> links.add(new UtilizationEngine.Link(id,post.toString(),h)));
            agents.add(new UtilizationEngine.Agent(id,e.employmentStartDate,null,worked,durations,measured));
            for (EmployeeUnavailabilitySnapshot u : absences.getOrDefault(e.employeeId,List.of()))
                unavailable.add(new UtilizationEngine.Absence(id,LocalDate.ofInstant(u.startsAt,ZONE),LocalDate.ofInstant(u.endsAt.minusSeconds(1),ZONE)));
        }
        return UtilizationEngine.calculate(start,posts,agents,links,unavailable);
    }

    /** Días de semanas con plan publicado o cerrado por compañía, desde un ciclo atrás hasta 56 días desde hoy. */
    private Map<UUID,Set<LocalDate>> publishedDays(LocalDate start, Set<UUID> companies) {
        LocalDate first = start.minusDays(UtilizationEngine.LOOKBACK_DAYS), last = start.plusDays(55);
        Map<UUID,Set<LocalDate>> days = new HashMap<>();
        for (AssignmentPlanEntity plan : AssignmentPlanEntity.<AssignmentPlanEntity>list(
                "instanceCountryId=?1 and companyId in ?2 and status in ('PUBLISHED','CLOSED') and weekStart>?3 and weekStart<=?4",
                tenant.instanceCountryId(),companies,first.minusDays(7),last))
            for (int i = 0; i < 7; i++) {
                LocalDate d = plan.weekStart.plusDays(i);
                if (!d.isBefore(first) && !d.isAfter(last)) days.computeIfAbsent(plan.companyId,k->new TreeSet<>()).add(d);
            }
        return days;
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
    static boolean matches(Person p,String q,UUID company,String role,String city,String score,String skill,String availability) {
        if (!text(q).isEmpty() && !normalize(p.name+" "+text(p.identificationNumber)).contains(normalize(q.trim()))) return false;
        if (company!=null&&!company.equals(p.companyId)) return false;
        if (!text(role).isEmpty()&&!role.equals(p.role)) return false;
        if (!text(city).isEmpty()&&!p.cities.contains(city)) return false;
        if (!text(skill).isEmpty()&&p.skills.stream().noneMatch(s->s.code.equals(skill)&&s.level!=null&&s.level.signum()>0)) return false;
        if (!text(score).isEmpty() && (p.idScore==null || ("0".equals(score)?p.idScore.doubleValue()>=6.5:p.idScore.doubleValue()<Double.parseDouble(score)))) return false;
        return switch(text(availability)) {
            case "AVAILABLE" -> p.available;
            case "UNAVAILABLE" -> !p.available;
            case "UNASSIGNED" -> p.utilization.posts().isEmpty();
            case "OVERLOADED" -> p.utilization.fraction()>1+1e-7;
            default -> true;
        };
    }
    /** Género: el código guardado (sin traducir), comparado sin mayúsculas ni espacios. Vacío no filtra. */
    static boolean matchesGender(Person p,String gender) {
        return text(gender).isEmpty() || p.genero!=null && p.genero.trim().equalsIgnoreCase(gender.trim());
    }
    /** Agregado como la calculadora: promedio del IU de quienes tienen cálculo válido; con errores no entran en los porcentajes. */
    static Summary summarize(List<Person> people) {
        var scores = people.stream().map(Person::idScore).filter(Objects::nonNull).mapToDouble(BigDecimal::doubleValue).average();
        var iu7 = people.stream().map(p->p.utilization.m7()).filter(m->m!=null&&m.iu()!=null).mapToDouble(UtilizationEngine.Metric::iu).average();
        var iu56 = people.stream().map(p->p.utilization.m56()).filter(m->m!=null&&m.iu()!=null).mapToDouble(UtilizationEngine.Metric::iu).average();
        List<Person> valid = people.stream().filter(p->p.utilization.m7()!=null).toList();
        double free7 = valid.stream().mapToDouble(p->p.utilization.m7().free()==null?0:p.utilization.m7().free()).sum();
        double pool7 = valid.stream().mapToDouble(p->p.utilization.m7().pool()==null?0:p.utilization.m7().pool()).sum();
        return new Summary(people.size(),people.stream().filter(Person::available).count(),scores.isPresent()?scores.getAsDouble():null,
            iu7.isPresent()?UtilizationEngine.round(iu7.getAsDouble()):null,iu56.isPresent()?UtilizationEngine.round(iu56.getAsDouble()):null,
            valid.stream().filter(p->p.utilization.fraction()==0).count(),people.stream().filter(p->p.utilization.fraction()>1+1e-7).count(),
            people.size()-valid.size(),UtilizationEngine.round(free7),UtilizationEngine.round(pool7));
    }
    private static Options options(List<Person> people) {
        Map<String,String> companies = new TreeMap<>(), roles = new TreeMap<>(), cities = new TreeMap<>(), skills = new TreeMap<>(), genders = new TreeMap<>();
        for(Person p:people) {
            companies.put(p.companyId.toString(),p.company); roles.put(p.role,p.role);
            p.cities.forEach(c->cities.put(c,c)); p.skills.forEach(s->skills.put(s.code,s.label));
            if(p.genero!=null) genders.put(p.genero,p.genero);
        }
        return new Options(options(companies),options(roles),options(cities),options(skills),options(genders));
    }
    private static List<Option> options(Map<String,String> values) {
        return values.entrySet().stream().map(e->new Option(e.getKey(),e.getValue())).sorted(Comparator.comparing(Option::label)).toList();
    }
    private static List<Skill> skills(EmployeeSkillSnapshot s) {
        if(s==null)return List.of();
        return List.of(new Skill("ACCESS","Control de acceso",s.skillAccess), new Skill("PATROL","Patrullas operativas",s.skillPatrol),
            new Skill("CRITERION","Criterio operativo",s.skillObservation),new Skill("TACTICAL","Condición táctica",s.skillTactical),
            new Skill("CUSTOMER","Atención al cliente",s.skillCustomer),new Skill("PORTE","Porte Cajamarca",s.skillCommunication),
            new Skill("ATTENDANCE","Asistencia",s.skillDiscipline),new Skill("LEADERSHIP","Liderazgo",s.skillResponse));
    }
    static String normalize(String value) { return Normalizer.normalize(text(value),Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT); }
    private static String text(String value) { return value==null?"":value; }
}
