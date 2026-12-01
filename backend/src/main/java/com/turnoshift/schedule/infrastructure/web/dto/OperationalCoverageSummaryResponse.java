package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.coverage.OperationalCoverageSummary;

/**
 * Totales consolidados de la cobertura operativa.
 */
public record OperationalCoverageSummaryResponse(
        int requirementsCount,
        int fullyCoveredCount,
        int deficitCount,
        long totalRequiredSeconds,
        long totalCoveredSeconds,
        long totalDeficitSeconds,
        Double coveragePercentage
) {
    public static OperationalCoverageSummaryResponse from(OperationalCoverageSummary s) {
        return new OperationalCoverageSummaryResponse(
                s.requirementsCount(),
                s.fullyCoveredCount(),
                s.deficitCount(),
                s.totalRequiredSeconds(),
                s.totalCoveredSeconds(),
                s.totalDeficitSeconds(),
                s.coveragePercentage()
        );
    }
}
