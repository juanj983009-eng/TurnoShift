package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.coverage.CoverageSource;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageReport;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Reporte general de cobertura operativa de personal para la planificación semanal.
 */
public record OperationalCoverageReportResponse(
        CoverageSource source,
        UUID sourceIdentifier,
        String sourceDescription,
        UUID organizationId,
        UUID siteId,
        LocalDate weekStart,
        String timeZone,
        OperationalCoverageStatus status,
        String statusMessage,
        OperationalCoverageSummaryResponse summary,
        List<RequirementCoverageResponse> items
) {
    public static OperationalCoverageReportResponse from(OperationalCoverageReport report) {
        return new OperationalCoverageReportResponse(
                report.source(),
                report.sourceIdentifier(),
                report.sourceDescription(),
                report.organizationId(),
                report.siteId(),
                report.weekStart(),
                report.timeZone(),
                report.status(),
                report.statusMessage(),
                OperationalCoverageSummaryResponse.from(report.summary()),
                report.items().stream().map(RequirementCoverageResponse::from).toList()
        );
    }
}
