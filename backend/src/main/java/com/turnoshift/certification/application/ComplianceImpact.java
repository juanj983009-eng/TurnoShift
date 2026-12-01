package com.turnoshift.certification.application;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.List;

/**
 * Reporte de impacto de cumplimiento sobre compromisos publicados oficiales.
 *
 * <p>Identifica turnos en curso o futuros que quedan en estado de deficiencia
 * tras una mutación administrativa (revocación de acreditación, ajuste de vigencia,
 * cambio de requisitos de puesto o desactivación de catálogo).
 */
public record ComplianceImpact(
        @JsonProperty("hasAffectedPublishedShifts") boolean hasAffectedPublishedShifts,
        @JsonProperty("affectedPublishedShiftsCount") int affectedPublishedShiftsCount,
        @JsonProperty("affectedSchedules") List<AffectedPublishedShiftDetail> affectedSchedules
) {

    public static ComplianceImpact empty() {
        return new ComplianceImpact(false, 0, List.of());
    }

    public static ComplianceImpact of(List<AffectedPublishedShiftDetail> affectedSchedules) {
        if (affectedSchedules == null || affectedSchedules.isEmpty()) {
            return empty();
        }
        return new ComplianceImpact(true, affectedSchedules.size(), Collections.unmodifiableList(affectedSchedules));
    }
}
