package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Entidades del sorteo automático de puestos (V209). Una por archivo no aporta; viven juntas por cohesión. */
public final class DrawEntities {
    private DrawEntities() {}

    @Entity(name = "PointDrawConfig") @Table(name = "point_draw_config")
    public static class Config extends BaseEntity {
        @Column(name = "point_id", nullable = false) public UUID pointId;
        @Column(nullable = false) public boolean enabled;
        @Column(name = "enabled_at") public Instant enabledAt;
        @Column(nullable = false) public int version;
        @Column(name = "updated_by", nullable = false) public String updatedBy;
    }

    @Entity(name = "PointDrawConfigHistory") @Table(name = "point_draw_config_history")
    public static class ConfigHistory extends BaseEntity {
        @Column(name = "point_id", nullable = false) public UUID pointId;
        @Column(nullable = false) public boolean enabled;
        @Column(nullable = false, columnDefinition = "text") public String reason;
        @Column(name = "post_count", nullable = false) public int postCount;
        @Column(name = "changed_by", nullable = false) public String changedBy;
    }

    @Entity(name = "PointDrawPost") @Table(name = "point_draw_post")
    public static class ParticipantPost extends BaseEntity {
        @Column(name = "point_id", nullable = false) public UUID pointId;
        @Column(name = "post_id", nullable = false) public UUID postId;
    }

    @Entity(name = "ShiftDraw") @Table(name = "shift_draw")
    public static class Draw extends BaseEntity {
        @Column(name = "point_id", nullable = false) public UUID pointId;
        @Column(name = "relevo_key", nullable = false) public String relevoKey;
        @Column(name = "assignment_plan_id") public UUID assignmentPlanId;
        @Column(nullable = false) public String status;
        @Column(columnDefinition = "text") public String reason;
        @Column(name = "executed_at", nullable = false) public Instant executedAt;
        @Column(name = "relevo_starts_at", nullable = false) public Instant relevoStartsAt;
        @Column(name = "config_version") public Integer configVersion;
        @Column(name = "slot_count", nullable = false) public int slotCount;
        @Column(name = "executed_by", nullable = false) public String executedBy;
    }

    @Entity(name = "ShiftDrawEntry") @Table(name = "shift_draw_entry")
    public static class Entry extends BaseEntity {
        @Column(name = "draw_id", nullable = false) public UUID drawId;
        @Column(name = "employee_id", nullable = false) public UUID employeeId;
        @Column(name = "from_shift_id", nullable = false) public UUID fromShiftId;
        @Column(name = "from_post_id", nullable = false) public UUID fromPostId;
        @Column(name = "to_shift_id", nullable = false) public UUID toShiftId;
        @Column(name = "to_post_id", nullable = false) public UUID toPostId;
        @Column(name = "assignment_id", nullable = false) public UUID assignmentId;
    }
}
