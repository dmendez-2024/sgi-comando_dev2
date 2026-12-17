package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

/** Un corte automático del motor de utilización (02:00 o 14:00). status: RUNNING, OK o FAILED. */
@Entity
@Table(name="utilization_cut")
public class UtilizationCutEntity extends BaseEntity {
    @Column(name="cut_date", nullable=false) public LocalDate cutDate;
    @Column(nullable=false, length=5) public String slot;
    @Column(name="period_start", nullable=false) public LocalDate periodStart;
    @Column(name="period_end", nullable=false) public LocalDate periodEnd;
    @Column(nullable=false, length=16) public String status;
    @Column(nullable=false) public int attempts;
    @Column(name="started_at", nullable=false) public Instant startedAt;
    @Column(name="finished_at") public Instant finishedAt;
    @Column(nullable=false) public int processed;
    @Column(nullable=false) public int failed;
    @Column(name="error_message", columnDefinition="text") public String errorMessage;
}
