package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Respuesta DTO con los datos de un requisito de dotación operativa de personal.
 */
public record StaffingRequirementResponse(
        UUID id,
        UUID organizationId,
        UUID siteId,
        LocalDate weekStart,
        LocalDate requirementDate,
        UUID positionId,
        String positionName,
        String positionCode,
        LocalTime startTime,
        LocalTime endTime,
        int minEmployees,
        long lockVersion,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt
) {
    public static StaffingRequirementResponse from(StaffingRequirement req, String positionName, String positionCode) {
        return new StaffingRequirementResponse(
                req.id(),
                req.organizationId(),
                req.siteId(),
                req.weekStart(),
                req.requirementDate(),
                req.positionId(),
                positionName,
                positionCode,
                req.startTime(),
                req.endTime(),
                req.minEmployees(),
                req.lockVersion(),
                req.createdByUserId(),
                req.createdAt(),
                req.updatedAt()
        );
    }

    public static StaffingRequirementResponse from(StaffingRequirementWithPosition reqWithPos) {
        return from(reqWithPos.requirement(), reqWithPos.positionName(), reqWithPos.positionCode());
    }
}
