package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta para consultas organizacionales de asistencia con datos del colaborador.
 */
public record AttendanceRecordWithEmployeeResponse(
        UUID id,
        UUID employeeId,
        String employeeCode,
        String employeeDisplayName,
        Instant clockInAt,
        Instant clockOutAt,
        String status,
        Instant createdAt,
        Instant updatedAt,
        Instant originalClockInAt,
        Instant originalClockOutAt,
        boolean isCorrected,
        long lockVersion
) {
    public AttendanceRecordWithEmployeeResponse(
            UUID id,
            UUID employeeId,
            String employeeCode,
            String employeeDisplayName,
            Instant clockInAt,
            Instant clockOutAt,
            String status,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(id, employeeId, employeeCode, employeeDisplayName, clockInAt, clockOutAt, status, createdAt, updatedAt, null, null, false, 0L);
    }

    public static AttendanceRecordWithEmployeeResponse fromDomain(AttendanceRecordWithEmployee record) {
        if (record == null) {
            return null;
        }
        return new AttendanceRecordWithEmployeeResponse(
                record.id(),
                record.employeeId(),
                record.employeeCode(),
                record.employeeDisplayName(),
                record.clockInAt(),
                record.clockOutAt(),
                record.status().name(),
                record.createdAt(),
                record.updatedAt(),
                record.originalClockInAt(),
                record.originalClockOutAt(),
                record.isCorrected(),
                record.lockVersion()
        );
    }
}
