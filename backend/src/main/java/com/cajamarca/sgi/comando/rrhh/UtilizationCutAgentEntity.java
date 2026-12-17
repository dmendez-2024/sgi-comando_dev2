package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.util.UUID;

/** Resultado de un colaborador en un corte: {@link UtilizationCutStore.AgentSnapshot} en JSON. */
@Entity
@Table(name="utilization_cut_agent")
public class UtilizationCutAgentEntity extends BaseEntity {
    @Column(name="cut_id", nullable=false) public UUID cutId;
    @Column(name="employee_id", nullable=false) public UUID employeeId;
    @Column(name="company_id", nullable=false) public UUID companyId;
    @Column(nullable=false, length=32) public String status;
    @Column(name="result_json", nullable=false, columnDefinition="text") public String resultJson;
}
