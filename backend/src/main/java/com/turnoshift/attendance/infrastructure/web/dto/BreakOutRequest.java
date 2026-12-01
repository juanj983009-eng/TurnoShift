package com.turnoshift.attendance.infrastructure.web.dto;

import java.util.UUID;

/**
 * Petición para registrar la finalización de una pausa intrajornada activa.
 * Exige identificar jornada y pausa concretas con control de concurrencia.
 */
public record BreakOutRequest(
        UUID attendanceRecordId,
        UUID attendanceBreakId,
        Long expectedBreakLockVersion
) {
}
