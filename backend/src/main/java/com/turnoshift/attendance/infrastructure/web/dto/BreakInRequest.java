package com.turnoshift.attendance.infrastructure.web.dto;

import java.util.UUID;

/**
 * Petición para iniciar una pausa intrajornada vinculada a una jornada abierta.
 */
public record BreakInRequest(
        UUID attendanceRecordId,
        String breakType
) {
}
