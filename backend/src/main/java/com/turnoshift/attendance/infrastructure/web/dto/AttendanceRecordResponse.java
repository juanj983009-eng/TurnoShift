package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceRecord;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTO de respuesta para un registro de jornada de asistencia.
 */
public record AttendanceRecordResponse(
        UUID id,
        UUID employeeId,
        Instant clockInAt,
        Instant clockOutAt,
        String status,
        Instant createdAt,
        Instant updatedAt,
        Instant originalClockInAt,
        Instant originalClockOutAt,
        Boolean isCorrected,
        Long lockVersion,
        List<AttendanceBreakResponse> breaks
) {
    public AttendanceRecordResponse {
        if (isCorrected == null) isCorrected = Boolean.FALSE;
        if (lockVersion == null) lockVersion = 0L;
        if (breaks == null) breaks = List.of();
    }

    public AttendanceRecordResponse(
            UUID id,
            UUID employeeId,
            Instant clockInAt,
            Instant clockOutAt,
            String status,
            Instant createdAt,
            Instant updatedAt,
            Instant originalClockInAt,
            Instant originalClockOutAt,
            Boolean isCorrected,
            Long lockVersion
    ) {
        this(id, employeeId, clockInAt, clockOutAt, status, createdAt, updatedAt, originalClockInAt, originalClockOutAt, isCorrected, lockVersion, List.of());
    }

    public static AttendanceRecordResponse fromDomain(AttendanceRecord record) {
        if (record == null) {
            return null;
        }
        List<AttendanceBreakResponse> breakResponses = record.breaks() != null
                ? record.breaks().stream().map(AttendanceBreakResponse::fromDomain).toList()
                : List.of();
        return new AttendanceRecordResponse(
                record.id(),
                record.employeeId(),
                record.clockInAt(),
                record.clockOutAt(),
                record.status().name(),
                record.createdAt(),
                record.updatedAt(),
                record.originalClockInAt(),
                record.originalClockOutAt(),
                record.isCorrected(),
                record.lockVersion(),
                breakResponses
        );
    }
}
