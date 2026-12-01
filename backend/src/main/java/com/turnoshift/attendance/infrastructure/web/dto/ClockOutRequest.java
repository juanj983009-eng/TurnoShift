package com.turnoshift.attendance.infrastructure.web.dto;

import java.util.UUID;

/**
 * Petición para registrar la salida oficial de una jornada laboral.
 * Identifica explícitamente la jornada abierta que se pretende cerrar para evitar
 * que una solicitud tardía pueda cerrar una jornada posterior distinta.
 *
 * <p>Para la acción conjunta "Finalizar pausa y marcar salida ahora", incluye
 * {@code closeOpenBreak = true}, {@code attendanceBreakId} y las versiones de bloqueo esperadas.
 */
public record ClockOutRequest(
        UUID attendanceRecordId,
        Long expectedRecordLockVersion,
        Boolean closeOpenBreak,
        UUID attendanceBreakId,
        Long expectedBreakLockVersion
) {
    public ClockOutRequest(UUID attendanceRecordId) {
        this(attendanceRecordId, null, Boolean.FALSE, null, null);
    }
}
