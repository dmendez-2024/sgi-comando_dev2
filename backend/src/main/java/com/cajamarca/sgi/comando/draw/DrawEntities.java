package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Entidades del sorteo automático de puestos (V209, grupos en V254). Una por archivo no aporta; viven juntas por cohesión. */
public final class DrawEntities {
    private DrawEntities() {}

    /** Sorteo con nombre: puestos de uno o varios puntos del mismo cliente y Compañía. */
    @Entity(name = "PositionDrawGroup") @Table(name = "position_draw_group")
    public static class Group extends BaseEntity {
        @Column(name = "client_id", nullable = false) public UUID clientId;
        @Column(name = "company_id", nullable = false) public UUID companyId;
        @Column(nullable = false, length = 120) public String name;
        @Column(nullable = false) public boolean enabled;
        @Column(name = "enabled_at") public Instant enabledAt;
        /** Último cambio de puestos o activación: solo se sortean días cuyo primer turno empieza después. */
        @Column(name = "effective_after") public Instant effectiveAfter;
        @Column(nullable = false) public int version;
        @Column(name = "legacy_point_id") public UUID legacyPointId;
        @Column(name = "created_by", nullable = false) public String createdBy;
        @Column(name = "updated_by", nullable = false) public String updatedBy;
    }

    /** Un puesto está en un solo grupo, activo o no (UNIQUE por puesto en V254). */
    @Entity(name = "PositionDrawGroupPost") @Table(name = "position_draw_group_post")
    public static class GroupPost extends BaseEntity {
        @Column(name = "group_id", nullable = false) public UUID groupId;
        @Column(name = "post_id", nullable = false) public UUID postId;
    }

    @Entity(name = "PositionDrawGroupHistory") @Table(name = "position_draw_group_history")
    public static class GroupHistory extends BaseEntity {
        @Column(name = "group_id", nullable = false) public UUID groupId;
        @Column(nullable = false) public String action;
        @Column(columnDefinition = "text") public String reason;
        @Column(name = "version_before") public Integer versionBefore;
        @Column(name = "version_after") public Integer versionAfter;
        @Column(name = "enabled_before") public Boolean enabledBefore;
        @Column(name = "enabled_after", nullable = false) public boolean enabledAfter;
        @Column(name = "name_before") public String nameBefore;
        @Column(name = "name_after", nullable = false) public String nameAfter;
        @Column(name = "added_posts", columnDefinition = "text") public String addedPosts;
        @Column(name = "removed_posts", columnDefinition = "text") public String removedPosts;
        @Column(name = "post_count", nullable = false) public int postCount;
        @Column(name = "changed_by", nullable = false) public String changedBy;
    }

    @Entity(name = "ShiftDraw") @Table(name = "shift_draw")
    public static class Draw extends BaseEntity {
        @Column(name = "draw_group_id") public UUID drawGroupId;
        /** Solo cuando todos los puestos del sorteo son del mismo punto; null en un sorteo entre puntos. */
        @Column(name = "point_id") public UUID pointId;
        /** Nombre y puestos del grupo al ejecutar: una edición posterior no cambia lo que se lee del resultado. */
        @Column(name = "group_name") public String groupName;
        @Column(name = "membership_json", columnDefinition = "text") public String membershipJson;
        /** Puestos que no se intercambiaron ese día y por qué (lista de PositionDrawService.Omission); null en resultados anteriores a V255. */
        @Column(name = "omitted_json", columnDefinition = "text") public String omittedJson;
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
        @Column(name = "from_point_id", nullable = false) public UUID fromPointId;
        @Column(name = "to_shift_id", nullable = false) public UUID toShiftId;
        @Column(name = "to_post_id", nullable = false) public UUID toPostId;
        @Column(name = "to_point_id", nullable = false) public UUID toPointId;
        @Column(name = "assignment_id", nullable = false) public UUID assignmentId;
    }
}
