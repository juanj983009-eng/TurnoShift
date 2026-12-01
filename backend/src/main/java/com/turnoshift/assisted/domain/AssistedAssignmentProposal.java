package com.turnoshift.assisted.domain;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Propuesta en memoria generada por el motor de asignación asistida determinista.
 * Contiene los turnos preexistentes preservados (PRESERVE_EXISTING), las nuevas
 * asignaciones sugeridas, el conjunto combinado, el informe estructurado por tramos
 * y el resultado de validación emitido por {@link ScheduleValidationEngine}.
 *
 * <p>Las advertencias operativas (como el exceso de jornada semanal conforme a la política)
 * se encuentran encapsuladas en {@link ScheduleValidationResult#warnings()}, distinguiéndose
 * conceptualmente de los motivos de descarte que impiden la cobertura de una vacante.
 */
public record AssistedAssignmentProposal(
        UUID siteId,
        LocalDate weekStart,
        int preservedExistingCount,
        int newlyAssignedCount,
        List<DraftAssignment> proposedAssignments,
        List<DraftAssignment> combinedAssignments,
        AssistedAssignmentReport report,
        ScheduleValidationResult validationResult
) {
    public AssistedAssignmentProposal {
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        Objects.requireNonNull(report, "report no puede ser nulo");
        Objects.requireNonNull(validationResult, "validationResult no puede ser nulo");
        if (preservedExistingCount < 0 || newlyAssignedCount < 0) {
            throw new IllegalArgumentException("Los conteos de asignaciones no pueden ser negativos");
        }
        proposedAssignments = proposedAssignments == null ? List.of() : List.copyOf(proposedAssignments);
        combinedAssignments = combinedAssignments == null ? List.of() : List.copyOf(combinedAssignments);
    }
}
