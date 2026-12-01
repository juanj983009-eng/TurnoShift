package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.coverage.CoverageStatus;
import com.turnoshift.schedule.domain.coverage.RequirementCoverageResult;

import java.util.List;

/**
 * Evaluación de cobertura de un requisito específico contra los turnos planificados.
 */
public record RequirementCoverageResponse(
        StaffingRequirementResponse requirement,
        CoverageStatus status,
        long totalSeconds,
        long coveredSeconds,
        long deficitSeconds,
        double coveragePercentage,
        List<CoverageSegmentResponse> segments
) {
    public static RequirementCoverageResponse from(RequirementCoverageResult res) {
        return new RequirementCoverageResponse(
                StaffingRequirementResponse.from(res.requirement(), res.positionName(), res.positionCode()),
                res.status(),
                res.totalSeconds(),
                res.coveredSeconds(),
                res.deficitSeconds(),
                res.coveragePercentage(),
                res.segments().stream().map(CoverageSegmentResponse::from).toList()
        );
    }
}
