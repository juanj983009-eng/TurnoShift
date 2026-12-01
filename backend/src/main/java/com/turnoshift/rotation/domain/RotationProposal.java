package com.turnoshift.rotation.domain;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Propuesta de planificación generada en memoria a partir de la proyección de ciclos rotativos.
 * Contiene los turnos preexistentes preservados (PRESERVE_EXISTING), los nuevos turnos proyectados,
 * el conjunto combinado y el informe determinista emitido por ScheduleValidationEngine.
 */
public record RotationProposal(
        UUID siteId,
        LocalDate weekStart,
        int preservedExistingCount,
        int newlyProjectedCount,
        List<DraftAssignment> projectedAssignments,
        List<DraftAssignment> combinedAssignments,
        ScheduleValidationResult validationResult
) {
    public RotationProposal {
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        projectedAssignments = projectedAssignments == null ? List.of() : List.copyOf(projectedAssignments);
        combinedAssignments = combinedAssignments == null ? List.of() : List.copyOf(combinedAssignments);
        Objects.requireNonNull(validationResult, "validationResult no puede ser nulo");
    }
}
