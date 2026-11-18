package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "dho_employee_separation_receipt")
public class DhoEmployeeSeparationReceipt extends BaseEntity {
    @Column(name = "idempotency_key", nullable = false, length = 160) public String idempotencyKey;
    @Column(name = "content_hash", nullable = false, length = 64) public String contentHash;
    @Column(name = "separation_id", nullable = false, length = 160) public String separationId;
    @Column(name = "processing_status", nullable = false, length = 32) public String processingStatus;
    @Column(name = "processed_at", nullable = false) public Instant processedAt;
}
