package com.cajamarca.sgi.comando.obsint;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Corte semanal o mensual de OBSINT. El PDF y el snapshot no se reescriben: una versión nueva reemplaza a la anterior. */
@Entity
@Table(name = "obsint_managerial_report")
public class ObsintManagerialReport extends PanacheEntityBase {
    @Id public UUID id;
    @Column(name = "instance_country_id", nullable = false) public UUID instanceCountryId;
    @Column(nullable = false, length = 8) public String periodicity;
    @Column(name = "period_start", nullable = false) public LocalDate periodStart;
    @Column(name = "period_end", nullable = false) public LocalDate periodEnd;
    @Column(name = "zone_id", nullable = false, length = 64) public String zoneId;
    @Column(name = "scope_type", nullable = false, length = 16) public String scopeType;
    @Column(name = "scope_key", nullable = false, length = 500) public String scopeKey;
    @Column(name = "scope_label", nullable = false, length = 400) public String scopeLabel;
    @Column(nullable = false, length = 32) public String status;
    @Column(name = "report_version", nullable = false) public int reportVersion;
    @Column(name = "source_sha256", nullable = false, length = 64) public String sourceSha256;
    @Column(name = "pdf_sha256", nullable = false, length = 64) public String pdfSha256;
    @Column(name = "snapshot_json", nullable = false, columnDefinition = "text") public String snapshotJson;
    @Column(name = "pdf_bytes", nullable = false) public byte[] pdfBytes;
    @Column(name = "generated_at", nullable = false) public Instant generatedAt;
    @Column(name = "cutoff_at", nullable = false) public Instant cutoffAt;
    @Column(nullable = false) public int executed;
    @Column(name = "yes_count", nullable = false) public int yesCount;
    @Column(name = "no_count", nullable = false) public int noCount;
    @Column(name = "uncertain_count", nullable = false) public int uncertainCount;
    @Column(name = "average_seconds") public Integer averageSeconds;
    @Column(nullable = false, length = 400) public String focus;
}
