package com.turnoshift.schedule.infrastructure.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Petición para registrar un nuevo requisito de dotación operativa de personal.
 */
public record CreateStaffingRequirementRequest(
        UUID siteId,
        LocalDate weekStart,
        LocalDate requirementDate,
        UUID positionId,
        LocalTime startTime,
        LocalTime endTime,
        int minEmployees
) {}
