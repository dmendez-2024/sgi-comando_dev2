package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import java.time.*;
import java.util.*;

@ApplicationScoped
public class CriticalIncidentHistory {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    public record Snapshot(boolean available,long panics,long incidents,Instant cutoff,Instant historyFrom) {
        long total(){return panics+incidents;}
    }
    public record PeriodSnapshot(boolean available,long reported,long open,long openPanics,long openIncidents,
                                  Instant cutoff,Instant historyFrom) {}

    public PeriodSnapshot during(Set<UUID> companies, UUID client, Instant from, Instant to, Instant cutoff, Instant now) {
        if (companies.isEmpty() || !from.isBefore(cutoff)) return new PeriodSnapshot(true,0,0,0,0,cutoff,null);
        List<?> coverage=em.createNativeQuery("select history_from from dashboard_critical_history_coverage where instance_country_id=:t")
            .setParameter("t",tenant.instanceCountryId()).getResultList();
        Object value=coverage.isEmpty()?null:coverage.getFirst();
        Instant since=value==null?null:value instanceof Instant i?i:value instanceof OffsetDateTime o?o.toInstant():((java.sql.Timestamp)value).toInstant();
        if(since==null||from.isBefore(since)||cutoff.isAfter(now))return new PeriodSnapshot(false,0,0,0,0,cutoff,since);
        NativeQuery<?> query=em.createNativeQuery("""
            with at_cutoff as (
              select h.*,row_number() over(partition by source_type,source_id order by recorded_at desc,id desc) n
              from dashboard_critical_case_history h
              where instance_country_id=:t and recorded_at<:cutoff and occurred_at<:cutoff
            ), at_start as (
              select h.*,row_number() over(partition by source_type,source_id order by recorded_at desc,id desc) n
              from dashboard_critical_case_history h
              where instance_country_id=:t and recorded_at<:from and occurred_at<:from
            ), cohort as (
              select source_type,source_id from at_start
              where n=1 and is_open and kind in ('INCIDENT','PANIC') and (kind='PANIC' or severity in ('CRITICAL','HIGH'))
                and company_id in (:companies)
                and (source_type<>'NOTIFICATION' or not exists (
                    select 1 from incident_notification linked
                    where linked.id=source_id and linked.instance_country_id=:t
                      and (linked.operational_report_id is not null
                           or linked.payload_json::jsonb->>'operationalReportId' is not null)))
              """+(client==null?"":" and client_id=:client\n")+"""
              union
              select source_type,source_id from at_cutoff
              where n=1 and kind in ('INCIDENT','PANIC') and (kind='PANIC' or severity in ('CRITICAL','HIGH'))
                and occurred_at>=:from and occurred_at<:to
                and company_id in (:companies)
                and (source_type<>'NOTIFICATION' or not exists (
                    select 1 from incident_notification linked
                    where linked.id=source_id and linked.instance_country_id=:t
                      and (linked.operational_report_id is not null
                           or linked.payload_json::jsonb->>'operationalReportId' is not null)))
              """+(client==null?"":" and client_id=:client\n")+"""
            ), cases_at_cutoff as (
              select h.* from at_cutoff h join cohort c using(source_type,source_id)
              where h.n=1 and h.company_id in (:companies)
            """+(client==null?"":" and h.client_id=:client")+"""
            ) select count(*),count(*) filter(where is_open),
                     count(*) filter(where is_open and kind='PANIC'),
                     count(*) filter(where is_open and kind='INCIDENT')
              from cases_at_cutoff
            """).unwrap(NativeQuery.class);
        query.setParameter("t",tenant.instanceCountryId()).setParameter("cutoff",cutoff).setParameter("from",from)
            .setParameter("to",to.isBefore(cutoff)?to:cutoff).setParameterList("companies",companies);
        if(client!=null)query.setParameter("client",client);
        Object[] counts=(Object[])query.getSingleResult();
        return new PeriodSnapshot(true,((Number)counts[0]).longValue(),((Number)counts[1]).longValue(),
            ((Number)counts[2]).longValue(),((Number)counts[3]).longValue(),cutoff,since);
    }
    public Snapshot at(Set<UUID> companies,UUID client,Instant cutoff,Instant now) {
        if(companies.isEmpty())return new Snapshot(true,0,0,cutoff,null);
        List<?> coverage=em.createNativeQuery("select history_from from dashboard_critical_history_coverage where instance_country_id=:t")
            .setParameter("t",tenant.instanceCountryId()).getResultList();
        Object value=coverage.isEmpty()?null:coverage.getFirst();
        Instant since=value==null?null:value instanceof Instant i?i:value instanceof OffsetDateTime o?o.toInstant():((java.sql.Timestamp)value).toInstant();
        if(since==null||cutoff.isBefore(since)||cutoff.isAfter(now))return new Snapshot(false,0,0,cutoff,since);
        NativeQuery<?> query=em.createNativeQuery("""
            with versions as (
             select h.*,row_number() over(partition by source_type,source_id order by recorded_at desc,id desc) n
             from dashboard_critical_case_history h where instance_country_id=:t and recorded_at<:cutoff
            ) select count(*) filter(where kind='PANIC'),count(*) filter(where kind='INCIDENT')
              from versions where n=1 and is_open and occurred_at<:cutoff and company_id in (:companies)
                and (source_type<>'NOTIFICATION' or not exists (
                    select 1 from incident_notification linked
                    where linked.id=source_id and linked.instance_country_id=:t
                      and (linked.operational_report_id is not null
                           or linked.payload_json::jsonb->>'operationalReportId' is not null)))
            """+(client==null?"":" and client_id=:client")).unwrap(NativeQuery.class);
        query.setParameter("t",tenant.instanceCountryId());query.setParameter("cutoff",cutoff);query.setParameterList("companies",companies);
        if(client!=null)query.setParameter("client",client);
        Object[] counts=(Object[])query.getSingleResult();
        return new Snapshot(true,((Number)counts[0]).longValue(),((Number)counts[1]).longValue(),cutoff,since);
    }
}
