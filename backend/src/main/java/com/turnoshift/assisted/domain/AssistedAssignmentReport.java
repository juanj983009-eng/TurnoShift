package com.turnoshift.assisted.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reporte integral estructurado emitido por el motor de asignación asistida.
 * Proporciona el resumen métrico global y el desglose tramo a tramo con motivos
 * de descarte de candidatos no aptos y respeto estricto de gobernanza multisede.
 */
public record AssistedAssignmentReport(
        UUID draftId,
        UUID siteId,
        LocalDate weekStart,
        Instant executedAt,
        AssistedAssignmentSummary summary,
        List<StaffingSegmentReport> segments
) {
    public AssistedAssignmentReport {
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        Objects.requireNonNull(executedAt, "executedAt no puede ser nulo");
        Objects.requireNonNull(summary, "summary no puede ser nulo");
        segments = segments == null ? List.of() : List.copyOf(segments);
    }
}
