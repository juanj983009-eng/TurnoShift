package com.turnoshift.schedule.infrastructure.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Petición para actualizar un requisito de dotación operativa con concurrencia optimista.
 */
public record UpdateStaffingRequirementRequest(
        LocalDate requirementDate,
        UUID positionId,
        LocalTime startTime,
        LocalTime endTime,
        int minEmployees,
        long expectedLockVersion
) {}
