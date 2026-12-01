package com.turnoshift.attendance.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Proyección de un registro de asistencia enriquecido con la información identificativa
 * del colaborador para vistas de consulta organizacional (Supervisores y Administradores).
 */
public record AttendanceRecordWithEmployee(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        String employeeCode,
        String employeeDisplayName,
        Instant clockInAt,
        Instant clockOutAt,
        AttendanceRecordStatus status,
        Instant createdAt,
        Instant updatedAt,
        Instant originalClockInAt,
        Instant originalClockOutAt,
        boolean isCorrected,
        long lockVersion
) {

    public AttendanceRecordWithEmployee(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            String employeeCode,
            String employeeDisplayName,
            Instant clockInAt,
            Instant clockOutAt,
            AttendanceRecordStatus status,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(id, organizationId, employeeId, employeeCode, employeeDisplayName, clockInAt, clockOutAt, status, createdAt, updatedAt, null, null, false, 0L);
    }

    public AttendanceRecordWithEmployee {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(clockInAt, "clockInAt no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
    }
}
