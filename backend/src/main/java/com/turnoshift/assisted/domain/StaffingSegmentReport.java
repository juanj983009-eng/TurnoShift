package com.turnoshift.assisted.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reporte detallado de cobertura para un tramo o requerimiento de dotación específico,
 * que desglosa la demanda requerida, la cobertura preexistente y conseguida,
 * los colaboradores asignados y los motivos de descarte de los candidatos no aptos.
 */
public record StaffingSegmentReport(
        UUID requirementId,
        UUID positionId,
        String positionName,
        LocalDate date,
        LocalTime startTime,
        LocalTime endTime,
        int requiredCount,
        int initiallyCoveredCount,
        int assignedCount,
        int finalCoveredCount,
        int remainingDeficit,
        SegmentCoverageStatus status,
        List<AssignedEmployeeSlot> assignedEmployees,
        List<DiscardedCandidate> discardedCandidates
) {
    public StaffingSegmentReport {
        Objects.requireNonNull(requirementId, "requirementId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(positionName, "positionName no puede ser nulo");
        Objects.requireNonNull(date, "date no puede ser nulo");
        Objects.requireNonNull(startTime, "startTime no puede ser nulo");
        Objects.requireNonNull(endTime, "endTime no puede ser nulo");
        if (requiredCount < 0) {
            throw new IllegalArgumentException("requiredCount no puede ser negativo");
        }
        if (initiallyCoveredCount < 0) {
            throw new IllegalArgumentException("initiallyCoveredCount no puede ser negativo");
        }
        if (assignedCount < 0) {
            throw new IllegalArgumentException("assignedCount no puede ser negativo");
        }
        if (finalCoveredCount < 0) {
            throw new IllegalArgumentException("finalCoveredCount no puede ser negativo");
        }
        if (remainingDeficit < 0) {
            throw new IllegalArgumentException("remainingDeficit no puede ser negativo");
        }

        assignedEmployees = assignedEmployees == null ? List.of() : List.copyOf(assignedEmployees);
        discardedCandidates = discardedCandidates == null ? List.of() : List.copyOf(discardedCandidates);

        // Se conservan finalCoveredCount y remainingDeficit calculados a partir de la presencia
        // real del tramo, sin sobrescribirlos con la suma de turnos asignados.
        if (status == null) {
            if (finalCoveredCount >= requiredCount) {
                status = SegmentCoverageStatus.TOTALMENTE_CUBIERTO;
            } else if (finalCoveredCount > 0) {
                status = SegmentCoverageStatus.PARCIALMENTE_CUBIERTO;
            } else {
                status = SegmentCoverageStatus.DEFICIT_TOTAL;
            }
        }
    }
}
