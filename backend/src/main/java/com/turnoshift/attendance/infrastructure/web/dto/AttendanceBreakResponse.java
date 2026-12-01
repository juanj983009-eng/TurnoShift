package com.turnoshift.attendance.infrastructure.web.dto;

import com.turnoshift.attendance.domain.AttendanceRecordBreak;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta para una pausa de jornada de asistencia.
 */
public record AttendanceBreakResponse(
        UUID id,
        UUID attendanceRecordId,
        UUID employeeId,
        String breakType,
        Instant breakInAt,
        Instant breakOutAt,
        Boolean isComputable,
        Integer durationMinutes,
        Boolean isCancelled,
        Boolean isCorrected,
        Long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public AttendanceBreakResponse {
        if (isComputable == null) isComputable = Boolean.FALSE;
        if (isCancelled == null) isCancelled = Boolean.FALSE;
        if (isCorrected == null) isCorrected = Boolean.FALSE;
        if (lockVersion == null) lockVersion = 0L;
    }

    public static AttendanceBreakResponse fromDomain(AttendanceRecordBreak breakRecord) {
        if (breakRecord == null) {
            return null;
        }
        return new AttendanceBreakResponse(
                breakRecord.id(),
                breakRecord.attendanceRecordId(),
                breakRecord.employeeId(),
                breakRecord.breakType(),
                breakRecord.breakInAt(),
                breakRecord.breakOutAt(),
                breakRecord.isComputable(),
                breakRecord.durationMinutes(),
                breakRecord.isCancelled(),
                breakRecord.isCorrected(),
                breakRecord.lockVersion(),
                breakRecord.createdAt(),
                breakRecord.updatedAt()
        );
    }
}
